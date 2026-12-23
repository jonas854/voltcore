package com.voltcore.app.feature.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.voltcore.app.BuildConfig
import com.voltcore.app.R
import com.voltcore.app.core.AppGraph
import com.voltcore.app.core.battery.CalibrationMode
import com.voltcore.app.core.battery.DiagnosticEntry
import com.voltcore.app.core.battery.TelemetryDiagnostics
import com.voltcore.app.core.data.VoltSettings
import com.voltcore.app.service.MonitorService
import com.voltcore.app.ui.components.ArMonogram
import com.voltcore.app.ui.components.GlassCard
import com.voltcore.app.ui.components.SectionLabel
import com.voltcore.app.ui.theme.VoltText
import com.voltcore.app.ui.theme.VoltTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

@Composable
fun SettingsRoute(graph: AppGraph) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val settings by graph.prefs.settings.collectAsStateWithLifecycle(initialValue = VoltSettings())
    val prefs = graph.prefs

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(WindowInsets.systemBars)
            .padding(horizontal = 18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Spacer(Modifier.height(8.dp))
            Text(
                "Configurações",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground,
            )
        }

        item {
            GlassCard {
                SectionLabel("Monitor ao vivo")
                Spacer(Modifier.height(4.dp))
                SettingSwitch(
                    "Mostrar notificação contínua",
                    "Uma leitura ao vivo de corrente, voltagem e temperatura na barra de notificações.",
                    settings.monitorEnabled,
                ) { on ->
                    scope.launch {
                        prefs.setMonitorEnabled(on)
                        if (on) MonitorService.start(context) else MonitorService.stop(context)
                    }
                }
                SettingSwitch(
                    "Somente enquanto carrega",
                    "Interrompe o serviço ao desconectar, sem consumir bateria.",
                    settings.monitorOnlyWhileCharging,
                ) { on -> scope.launch { prefs.setMonitorOnlyWhileCharging(on) } }
                SettingSlider(
                    title = "Taxa de atualização",
                    valueLabel = "${settings.sampleIntervalMs} ms",
                    value = settings.sampleIntervalMs.toFloat(),
                    range = 250f..5000f,
                    steps = 18,
                ) { v -> scope.launch { prefs.setSampleInterval(v.roundToInt()) } }
            }
        }

        item {
            GlassCard {
                SectionLabel("Alertas")
                Spacer(Modifier.height(4.dp))
                SettingSwitch(
                    "Carga completa",
                    "Avisa quando atingir 100%.",
                    settings.alertOnFull,
                ) { on -> scope.launch { prefs.setAlertOnFull(on) } }

                SettingSwitch(
                    "Alarme de limite de carga",
                    "Alerta em um nível definido. O VoltCore não consegue parar o carregador — " +
                        "nenhum app Android consegue — então é um lembrete para desconectar.",
                    settings.chargeLimitEnabled,
                ) { on -> scope.launch { prefs.setChargeLimitEnabled(on) } }
                if (settings.chargeLimitEnabled) {
                    SettingSlider(
                        title = "Limite",
                        valueLabel = "${settings.chargeLimitPercent}%",
                        value = settings.chargeLimitPercent.toFloat(),
                        range = 50f..100f,
                        steps = 9,
                    ) { v -> scope.launch { prefs.setChargeLimitPercent(v.roundToInt()) } }
                }

                SettingSwitch(
                    "Superaquecimento",
                    "Avisa quando a bateria ficar perigosamente quente.",
                    settings.alertOnOverheat,
                ) { on -> scope.launch { prefs.setAlertOnOverheat(on) } }
                if (settings.alertOnOverheat) {
                    SettingSlider(
                        title = "Limiar",
                        valueLabel = "${settings.overheatThresholdC} °C",
                        value = settings.overheatThresholdC.toFloat(),
                        range = 35f..60f,
                        steps = 24,
                    ) { v -> scope.launch { prefs.setOverheatThreshold(v.roundToInt()) } }
                }

                SettingSwitch(
                    "Bateria fraca",
                    "Avisa antes de a bateria acabar.",
                    settings.alertOnLowBattery,
                ) { on -> scope.launch { prefs.setAlertOnLowBattery(on) } }
                if (settings.alertOnLowBattery) {
                    SettingSlider(
                        title = "Avisar em",
                        valueLabel = "${settings.lowBatteryPercent}%",
                        value = settings.lowBatteryPercent.toFloat(),
                        range = 5f..50f,
                        steps = 8,
                    ) { v -> scope.launch { prefs.setLowBatteryPercent(v.roundToInt()) } }
                }
            }
        }

        item {
            GlassCard {
                SectionLabel("Congelamento automático")
                Spacer(Modifier.height(4.dp))
                SettingSwitch(
                    "Congelar quando a tela estiver desligada",
                    "Para os apps selecionados depois que o celular fica ocioso por um tempo. " +
                        "Precisa do Shizuku (app opcional) e de um app escolhido na aba Apps.",
                    settings.freezeOnScreenOff,
                ) { on -> scope.launch { prefs.setFreezeOnScreenOff(on) } }
                if (settings.freezeOnScreenOff) {
                    SettingSlider(
                        title = "Aguardar antes de congelar",
                        valueLabel = "${settings.freezeDelayMinutes} min",
                        value = settings.freezeDelayMinutes.toFloat(),
                        range = 0f..60f,
                        steps = 11,
                    ) { v -> scope.launch { prefs.setFreezeDelayMinutes(v.roundToInt()) } }
                    SettingSwitch(
                        "Retomar ao desbloquear",
                        "Traz esses apps de volta para você não encontrá-los mortos depois. " +
                            "Somente os apps que o VoltCore congelou automaticamente são retomados.",
                        settings.unfreezeOnUnlock,
                    ) { on -> scope.launch { prefs.setUnfreezeOnUnlock(on) } }
                }
            }
        }

        item {
            GlassCard {
                SectionLabel("O que o Impulso faz")
                Spacer(Modifier.height(4.dp))
                SettingSwitch(
                    "Parar apps selecionados",
                    "O principal fator: apps em segundo plano param de disputar energia.",
                    settings.boostFreezesApps,
                ) { on -> scope.launch { prefs.setBoostFreezesApps(on) } }
                SettingSwitch(
                    "Restringir trabalho em segundo plano",
                    "Move esses apps para o grupo restrito de espera para o sistema " +
                        "parar de atribuir tarefas a eles. Precisa do Shizuku.",
                    settings.boostRestrictsBuckets,
                ) { on -> scope.launch { prefs.setBoostRestrictsBuckets(on) } }
                SettingSwitch(
                    "Ativar Economia de bateria",
                    "Desativado por padrão: também limita o app que você está realmente usando, " +
                        "o que as pessoas tendem a culpar no celular.",
                    settings.boostEnablesBatterySaver,
                ) { on -> scope.launch { prefs.setBoostEnablesBatterySaver(on) } }
            }
        }

        item {
            GlassCard {
                SectionLabel("Tela")
                Spacer(Modifier.height(4.dp))
                SettingSwitch(
                    "Fahrenheit",
                    "Mostrar a temperatura em °F em vez de °C.",
                    settings.useFahrenheit,
                ) { on -> scope.launch { prefs.setUseFahrenheit(on) } }
                SettingSwitch(
                    "Cores Material You",
                    "Repinta o app a partir do seu papel de parede. Desativado por padrão porque as " +
                        "cores de velocidade de carga fazem parte da leitura.",
                    settings.dynamicColor,
                ) { on -> scope.launch { prefs.setDynamicColor(on) } }
                SettingSwitch(
                    "Manter a tela ligada",
                    "Útil ao acompanhar uma carga, mas a própria tela consome energia.",
                    settings.keepScreenOn,
                ) { on -> scope.launch { prefs.setKeepScreenOn(on) } }
            }
        }

        item {
            GlassCard {
                SectionLabel("Permissões e acesso")
                Spacer(Modifier.height(4.dp))
                ActionRow(
                    "Economia de bateria sem Shizuku",
                    "Permite que o Impulso ative a Economia de bateria. Execute uma vez em um computador (toque para " +
                        "copiar): $SECURE_SETTINGS_GRANT",
                ) {
                    context.getSystemService(ClipboardManager::class.java)
                        ?.setPrimaryClip(ClipData.newPlainText("adb command", SECURE_SETTINGS_GRANT))
                }
                ActionRow(
                    "Shizuku (opcional)",
                    "Não é necessário para nada exceto Pausar, Desativar e restringir " +
                        "o trabalho em segundo plano — o Android reserva isso para ferramentas do sistema. Todo o resto " +
                        "no VoltCore funciona sem ele.",
                ) { graph.privilege.openShizuku() }
                ActionRow(
                    "Acesso ao uso",
                    "Permite que o VoltCore ordene os apps por quanto você realmente os usa.",
                ) {
                    runCatching {
                        context.startActivity(
                            Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }
                }
                ActionRow(
                    "Otimização de bateria",
                    "Isente o VoltCore para o Android não encerrar o monitor ao vivo.",
                ) {
                    runCatching {
                        context.startActivity(
                            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }
                }
                ActionRow(
                    "Notificações",
                    "Necessário para a leitura ao vivo e todos os alertas.",
                ) {
                    runCatching {
                        context.startActivity(
                            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }
                }
            }
        }

        item {
            GlassCard {
                SectionLabel("Capacidade da bateria")
                Spacer(Modifier.height(4.dp))
                Text(
                    "Necessário para a porcentagem decimal da bateria. Seu celular informa o nível " +
                        "somente como número inteiro e não oferece contador de carga, então o VoltCore " +
                        "posiciona você dentro da porcentagem atual medindo quanto " +
                        "de carga passou — o que exige saber o tamanho da bateria.\n\n" +
                        "Insira o valor da ficha técnica do seu celular ou deixe em " +
                        "Automático e o VoltCore calcula a partir de quanta carga passa " +
                        "entre dois passos de porcentagem inteira.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                SettingSlider(
                    title = "Capacidade",
                    valueLabel = if (settings.batteryCapacityMah <= 0) {
                        val learned = settings.learnedCapacityMah
                        if (learned > 0f) "Automático (${learned.roundToInt()} mAh)" else "Automático"
                    } else {
                        "${settings.batteryCapacityMah} mAh"
                    },
                    value = settings.batteryCapacityMah.toFloat(),
                    range = 0f..8000f,
                    steps = 79,
                ) { v ->
                    val mah = v.roundToInt().let { if (it < 500) 0 else it }
                    scope.launch { prefs.setBatteryCapacity(mah) }
                }
            }
        }

        item {
            GlassCard {
                SectionLabel("Calibração de corrente")
                Spacer(Modifier.height(4.dp))
                Text(
                    "O Android documenta o sensor de corrente como microamperes, positivo enquanto " +
                        "carrega, mas muitos fabricantes invertem o sinal ou " +
                        "informam miliampères. O VoltCore descobre qual é observando leituras " +
                        "cuja direção ele já conhece. Corrija aqui se a " +
                        "leitura parecer errada.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                CalibrationMode.entries.forEach { mode ->
                    ChoiceRow(
                        label = mode.readable(),
                        selected = settings.calibrationMode == mode,
                    ) { scope.launch { prefs.setCalibrationMode(mode) } }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "Detectado: " + describeCalibration(settings),
                    style = VoltText.caption,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        item { DataSourcesCard() }

        item {
            GlassCard {
                SectionLabel("Dados")
                Spacer(Modifier.height(4.dp))
                ActionRow("Limpar histórico", "Exclui todas as amostras e sessões registradas.") {
                    scope.launch { graph.history.clearAll() }
                }
            }
        }

        item {
            GlassCard {
                SectionLabel("Sobre")
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ArMonogram(size = 44.dp)
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(
                            stringResource(R.string.app_name),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            "Versão ${BuildConfig.VERSION_NAME}  ·  por AR",
                            style = VoltText.caption,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    "As leituras vêm da API de bateria do Android e, quando o kernel " +
                        "permite, diretamente de /sys/class/power_supply — é assim que " +
                        "o VoltCore mostra a voltagem do carregador e o USB PD negociado ou " +
                        "o perfil Quick Charge. O que um aparelho não informa é mostrado " +
                        "como um traço, em vez de um zero inventado.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        item { Spacer(Modifier.height(100.dp)) }
    }
}

/**
 * What this specific phone is willing to report.
 *
 * Battery data availability differs enormously between manufacturers and fails silently —
 * Xiaomi's HyperOS, for instance, denies `/sys/class/power_supply` to every app including
 * the shell user, which alone removes charger voltage, USB PD detection, cycle count and
 * design capacity. Without this card the user just sees dashes and assumes the app is
 * broken.
 */
@Composable
private fun DataSourcesCard() {
    val context = LocalContext.current
    val colors = VoltTheme.colors
    var expanded by rememberSaveable { mutableStateOf(false) }

    val entries by produceState(initialValue = emptyList<DiagnosticEntry>()) {
        value = withContext(Dispatchers.IO) {
            runCatching { TelemetryDiagnostics(context).probe() }.getOrDefault(emptyList())
        }
    }

    GlassCard {
        Row(
            Modifier.fillMaxWidth().clickable { expanded = !expanded },
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                SectionLabel("Fontes de dados do aparelho")
                Spacer(Modifier.height(4.dp))
                val ok = entries.count { it.available }
                Text(
                    if (entries.isEmpty()) {
                        "Verificando…"
                    } else {
                        "$ok de ${entries.size} disponíveis neste aparelho. " +
                            "O que não está disponível aparece como um traço, não como um chute."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                if (expanded) "Ocultar" else "Mostrar",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
        }

        if (expanded && entries.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            entries.forEach { e ->
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        e.name,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        e.value ?: "unavailable",
                        style = VoltText.caption,
                        color = if (e.available) colors.good else colors.danger,
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingSwitch(
    title: String,
    subtitle: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onChange(!checked) }
            .padding(vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(10.dp))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun SettingSlider(
    title: String,
    valueLabel: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    onChange: (Float) -> Unit,
) {
    Column(Modifier.padding(vertical = 6.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                title,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                valueLabel,
                style = VoltText.readoutSmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onChange,
            valueRange = range,
            steps = steps,
        )
    }
}

@Composable
private fun ActionRow(title: String, subtitle: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            "Abrir",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

@Composable
private fun ChoiceRow(label: String, selected: Boolean, onClick: () -> Unit) {
    val accent = MaterialTheme.colorScheme.primary
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            if (selected) "●" else "○",
            color = if (selected) accent else MaterialTheme.colorScheme.outline,
        )
        Spacer(Modifier.width(10.dp))
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

private fun CalibrationMode.readable(): String = when (this) {
    CalibrationMode.AUTO -> "Detectar automaticamente"
    CalibrationMode.MICRO_AMPS -> "Microamperes"
    CalibrationMode.MICRO_AMPS_INVERTED -> "Microamperes, sinal invertido"
    CalibrationMode.MILLI_AMPS -> "Miliamperes"
    CalibrationMode.MILLI_AMPS_INVERTED -> "Miliamperes, sinal invertido"
}

private fun describeCalibration(settings: VoltSettings): String {
    val c = settings.calibration
    if (!c.confident) return "ainda aprendendo — conecte o carregador por alguns segundos"
    val units = if (c.milliAmpUnits) "milliamps" else "microamps"
    val sign = if (c.signFlipped) ", sinal invertido" else ""
    return "$units$sign"
}

private const val SECURE_SETTINGS_GRANT =
    "adb shell pm grant com.voltcore.app android.permission.WRITE_SECURE_SETTINGS"
