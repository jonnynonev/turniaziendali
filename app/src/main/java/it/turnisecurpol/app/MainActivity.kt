package it.turnisecurpol.app

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

private val Navy = Color(0xFF17243A)
private val Teal = Color(0xFF2CB7A5)
private val Background = Color(0xFFF3F6FA)
private const val PREFS = "turni_settings"
private const val KEY_SENDER = "sender_email"

data class ShiftSegment(val start: String, val end: String, val location: String, val role: String) {
    fun durationHours(): Double {
        fun toMinutes(value: String): Int {
            val p = value.split(":")
            return p[0].toInt() * 60 + p.getOrElse(1) { "0" }.toInt()
        }
        val from = toMinutes(start)
        var to = toMinutes(end)
        if (to <= from) to += 1440
        return (to - from) / 60.0
    }
}
data class Shift(val date: LocalDate, val segments: List<ShiftSegment>, val pdfName: String? = null) {
    val totalHours get() = segments.sumOf { it.durationHours() }
    val ordinaryHours get() = minOf(7.0, totalHours)
    val overtimeHours get() = maxOf(0.0, totalHours - 7.0)
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { TurniSecurpolApp(applicationContext) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TurniSecurpolApp(context: Context) {
    val prefs = remember { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }
    var senderEmail by remember { mutableStateOf(prefs.getString(KEY_SENDER, "turnazione_securpol2@securpolpuglia.it") ?: "") }
    var emailDraft by remember { mutableStateOf(senderEmail) }
    var savedMessage by remember { mutableStateOf(false) }
    var shownMonth by remember { mutableStateOf(YearMonth.of(2026, 12)) }
    var settingsVisible by remember { mutableStateOf(false) }
    var shifts by remember { mutableStateOf(emptyList<Shift>()) }
    var restReference by remember { mutableStateOf<LocalDate?>(null) }

    val monthShifts = shifts.filter { YearMonth.from(it.date) == shownMonth }
    val total = monthShifts.sumOf { it.totalHours }
    val ordinary = monthShifts.sumOf { it.ordinaryHours }
    val overtime = monthShifts.sumOf { it.overtimeHours }

    MaterialTheme(colorScheme = lightColorScheme(primary = Navy, secondary = Teal, background = Background)) {
        Scaffold(
            containerColor = Background,
            topBar = {
                TopAppBar(
                    title = { Text(if (settingsVisible) "Impostazioni" else "Turni Securpol") },
                    actions = {
                        IconButton(onClick = {
                            settingsVisible = !settingsVisible
                            emailDraft = senderEmail
                            savedMessage = false
                        }) { Icon(Icons.Default.Settings, contentDescription = "Impostazioni") }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Background)
                )
            }
        ) { padding ->
            if (settingsVisible) {
                Column(
                    Modifier.padding(padding).padding(20.dp).fillMaxSize().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text("Impostazioni", style = MaterialTheme.typography.headlineSmall)
                    Text("Indirizzo mittente delle email dei turni")
                    OutlinedTextField(
                        value = emailDraft,
                        onValueChange = { emailDraft = it; savedMessage = false },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("Email mittente") },
                        placeholder = { Text("es. turnazione@azienda.it") }
                    )
                    Button(
                        onClick = {
                            val cleaned = emailDraft.trim()
                            if (cleaned.contains("@") && cleaned.substringAfter("@").contains(".")) {
                                senderEmail = cleaned
                                prefs.edit().putString(KEY_SENDER, cleaned).apply()
                                savedMessage = true
                            } else {
                                savedMessage = false
                            }
                        },
                        enabled = emailDraft.trim().contains("@") && emailDraft.trim().substringAfter("@").contains(".")
                    ) { Text("Salva indirizzo") }
                    if (savedMessage) {
                        Text("Indirizzo salvato: $senderEmail", color = Teal)
                    }
                    Text("L'indirizzo viene conservato sul telefono. Quando sarà implementata la sincronizzazione Gmail, verrà usato come mittente del filtro.")
                    Divider()
                    Text("Oggetto email atteso: Stampa servizi per dipendente")
                    Text("Importazione prevista dal 1 dicembre 2026; ricerca su tutte le categorie Gmail.")
                    Text("La data stampata sul PDF è autorevole; incongruenze tra data e giorno della settimana vanno segnalate.")
                    Text("Turni spezzati: conserva ogni segmento. Turno 23–07: 8 ore sulla data stampata.")
                    Text("Prime 7 ore giornaliere ordinarie; ore successive straordinarie.")
                    Text("Riposo: ciclo di 5 giorni lavorativi + 1 riposo, da calcolare da una data di riposo verificata.")
                    Text("Nessuna notifica prevista.")
                    OutlinedButton(onClick = { restReference = LocalDate.of(2026, 12, 1) }) {
                        Text("Imposta data di riferimento di esempio")
                    }
                    Text(restReference?.let { "Data di riferimento: $it" } ?: "Data di riposo non impostata")
                }
            } else {
                Column(Modifier.padding(padding).padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(shownMonth.format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ITALIAN)),
                            style = MaterialTheme.typography.titleLarge)
                        Row {
                            TextButton(onClick = { shownMonth = shownMonth.minusMonths(1) }) { Text("‹") }
                            TextButton(onClick = { shownMonth = shownMonth.plusMonths(1) }) { Text("›") }
                        }
                    }
                    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Navy)) {
                        Column(Modifier.padding(18.dp)) {
                            Text("Totale del mese", color = Color.White.copy(alpha = .75f))
                            Text("%.1f ore".format(Locale.ITALIAN, total), color = Color.White,
                                style = MaterialTheme.typography.headlineLarge)
                            Spacer(Modifier.height(8.dp))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Ordinarie %.1f h".format(Locale.ITALIAN, ordinary), color = Color.White)
                                Text("Straordinario %.1f h".format(Locale.ITALIAN, overtime), color = Teal)
                            }
                        }
                    }
                    Text("Turni registrati", style = MaterialTheme.typography.titleMedium)
                    if (monthShifts.isEmpty()) {
                        Card(Modifier.fillMaxWidth()) {
                            Text("Nessun turno importato. Questa è una base iniziale: sincronizzazione Gmail, importazione PDF e archivio non sono ancora implementati.",
                                Modifier.padding(16.dp))
                        }
                    } else {
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(monthShifts.sortedBy { it.date }) { shift ->
                                Card(Modifier.fillMaxWidth()) {
                                    Column(Modifier.padding(12.dp)) {
                                        Text(shift.date.toString(), style = MaterialTheme.typography.titleMedium)
                                        shift.segments.forEach { Text("${it.start}–${it.end} · ${it.location} · ${it.role}") }
                                        Text("%.1f h | ord. %.1f | str. %.1f".format(
                                            Locale.ITALIAN, shift.totalHours, shift.ordinaryHours, shift.overtimeHours))
                                        shift.pdfName?.let { Text("PDF: $it", style = MaterialTheme.typography.bodySmall) }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
