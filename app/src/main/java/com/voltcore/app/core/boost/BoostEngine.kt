package com.voltcore.app.core.boost

import com.voltcore.app.core.battery.BatteryTelemetry
import com.voltcore.app.core.data.VoltPrefs
import com.voltcore.app.core.data.VoltSettings
import com.voltcore.app.core.privileged.FreezeMethod
import com.voltcore.app.core.privileged.PrivilegeManager
import com.voltcore.app.core.privileged.PrivilegeResult
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first

enum class BoostPhase { IDLE, BASELINE, APPLYING, VERIFYING, DONE, FAILED }

/** One thing boost tried to do, and whether it worked. */
data class BoostAction(
    val title: String,
    val detail: String,
    val applied: Boolean,
    val skippedReason: String? = null,
)

data class BoostState(
    val phase: BoostPhase = BoostPhase.IDLE,
    val progress: Float = 0f,
    /** Mean charging current before boost, mA. */
    val baselineMa: Float? = null,
    /** Mean charging current after boost, mA. */
    val resultMa: Float? = null,
    val actions: List<BoostAction> = emptyList(),
    val appsFrozen: Int = 0,
    val message: String? = null,
) {
    val gainMa: Float?
        get() {
            val a = baselineMa ?: return null
            val b = resultMa ?: return null
            return b - a
        }

    /** Percentage change; null when there is no usable baseline. */
    val gainPercent: Float?
        get() {
            val a = baselineMa ?: return null
            val g = gainMa ?: return null
            if (a <= 50f) return null
            return g / a * 100f
        }
}

/**
 * Reduces what the phone is spending so that more of the charger's output reaches the cell,
 * then measures whether it actually helped.
 *
 * A note on what this is not. No app can make a charger deliver more power on an unrooted
 * phone: the current is negotiated between the charger and the kernel's charging driver,
 * and nothing in the SDK can raise it. What is genuinely available is the other side of
 * the equation — the phone's own draw. Every milliamp the system is not spending on a
 * background app is a milliamp that ends up in the battery instead.
 *
 * So rather than showing an animation and claiming a speed-up, this samples the real
 * charging current before and after, and reports the measured difference including when
 * that difference is nil. Charging current also drifts on its own with level and
 * temperature, which is why the UI presents the number as an observation, not a promise.
 */
class BoostEngine(
    private val telemetry: BatteryTelemetry,
    private val privilege: PrivilegeManager,
    private val prefs: VoltPrefs,
) {

    private val _state = MutableStateFlow(BoostState())
    val state: StateFlow<BoostState> = _state.asStateFlow()

    /** Packages boost suspended, so they can be restored afterwards. */
    private val suspendedByBoost = mutableSetOf<String>()

    suspend fun boost() {
        if (_state.value.phase != BoostPhase.IDLE && _state.value.phase != BoostPhase.DONE) return

        val settings = prefs.settings.first()
        _state.value = BoostState(phase = BoostPhase.BASELINE, message = "Medindo o consumo de corrente…")

        val baseline = sampleCurrent(BASELINE_SAMPLES) { done ->
            _state.value = _state.value.copy(progress = done * 0.35f)
        }

        _state.value = _state.value.copy(
            phase = BoostPhase.APPLYING,
            baselineMa = baseline,
            progress = 0.35f,
            message = "Liberando energia…",
        )

        val actions = applyActions(settings)

        _state.value = _state.value.copy(
            actions = actions,
            progress = 0.6f,
            phase = BoostPhase.VERIFYING,
            message = "Verificando o que mudou…",
        )

        delay(SETTLE_MS)

        val after = sampleCurrent(VERIFY_SAMPLES) { done ->
            _state.value = _state.value.copy(progress = 0.6f + done * 0.4f)
        }

        _state.value = _state.value.copy(
            phase = BoostPhase.DONE,
            resultMa = after,
            progress = 1f,
            message = null,
        )
    }

    /** Undoes the reversible parts: suspended apps come back. */
    suspend fun restore() {
        val settings = prefs.settings.first()
        for (pkg in suspendedByBoost.toList()) {
            privilege.unfreeze(pkg, settings.freezeMethod)
        }
        suspendedByBoost.clear()
        _state.value = BoostState()
    }

    fun dismiss() {
        _state.value = BoostState()
    }

    private suspend fun applyActions(settings: VoltSettings): List<BoostAction> {
        val actions = mutableListOf<BoostAction>()
        val backend = privilege.activeBackend()

        if (settings.boostFreezesApps) {
            val targets = settings.frozenPackages.toList()
            when {
                targets.isEmpty() -> actions += BoostAction(
                    "Pausar apps em segundo plano",
                    "Nenhum app selecionado ainda",
                    applied = false,
                    skippedReason = "Escolha apps primeiro na aba Apps.",
                )

                else -> {
                    val method = if (backend != null) settings.freezeMethod else FreezeMethod.FORCE_STOP
                    var frozen = 0
                    for (pkg in targets) {
                        val result = privilege.freeze(pkg, method)
                        if (result is PrivilegeResult.Success) {
                            frozen++
                            if (method != FreezeMethod.FORCE_STOP) {
                                suspendedByBoost += pkg
                            }
                        }
                    }
                    _state.value = _state.value.copy(appsFrozen = frozen)
                    actions += BoostAction(
                        "Pausar apps em segundo plano",
                        "$frozen de ${targets.size} parados",
                        applied = frozen > 0,
                        skippedReason = if (frozen == 0) {
                            "Ative o auxiliar de parada forçada na aba Apps."
                        } else {
                            null
                        },
                    )
                }
            }
        }

        if (settings.boostRestrictsBuckets) {
            if (backend == null) {
                actions += BoostAction(
                    "Restringir trabalho em segundo plano",
                    "Precisa do Shizuku",
                    applied = false,
                    skippedReason = "Requer acesso ao shell.",
                )
            } else {
                var ok = 0
                for (pkg in settings.frozenPackages) {
                    if (backend.setStandbyBucket(pkg, "restricted") is PrivilegeResult.Success) ok++
                }
                actions += BoostAction(
                    "Restringir trabalho em segundo plano",
                    "$ok apps movidos para o grupo restrito",
                    applied = ok > 0,
                )
            }
        }

        if (settings.boostEnablesBatterySaver) {
            val result = privilege.putGlobalSetting("low_power", "1")
            actions += BoostAction(
                "Ativar Economia de bateria",
                if (result is PrivilegeResult.Success) "Ativado" else "Não foi possível alterar",
                applied = result is PrivilegeResult.Success,
                skippedReason = if (result !is PrivilegeResult.Success) {
                    "Precisa da permissão única via USB nas Configurações."
                } else {
                    null
                },
            )
        }

        return actions
    }

    /**
     * Mean charging current over a short window, ignoring the first reading because it is
     * often stale, and discarding the extremes so one spike does not define the baseline.
     */
    private suspend fun sampleCurrent(
        samples: Int,
        onProgress: (Float) -> Unit,
    ): Float? {
        val readings = mutableListOf<Float>()
        repeat(samples) { i ->
            val snapshot = telemetry.read()
            snapshot.currentMa?.let { if (i > 0) readings += it }
            onProgress((i + 1) / samples.toFloat())
            delay(SAMPLE_INTERVAL_MS)
        }
        if (readings.size < 3) return readings.average().toFloat().takeIf { readings.isNotEmpty() }

        val sorted = readings.sorted()
        val trimmed = sorted.subList(1, sorted.size - 1)
        return trimmed.average().toFloat()
    }

    private companion object {
        const val BASELINE_SAMPLES = 6
        const val VERIFY_SAMPLES = 6
        const val SAMPLE_INTERVAL_MS = 900L
        const val SETTLE_MS = 2500L
    }
}
