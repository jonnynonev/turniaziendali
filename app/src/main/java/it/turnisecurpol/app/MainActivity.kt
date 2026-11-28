package it.turnisecurpol.app

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tomroush.pdfbox.android.PDFBoxResourceLoader
import com.tomroush.pdfbox.pdmodel.PDDocument
import com.tomroush.pdfbox.text.PDFTextStripper
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

private val Navy = Color(0xFF17243A)
private val Teal = Color(0xFF2CB7A5)
private val Background = Color(0xFFF3F6FA)
private val CardBg = Color(0xFFFFFFFF)
private val WarningRed = Color(0xFFD32F2F)

private const val PREFS = "turni_settings"
private const val KEY_SENDER = "sender_email"
private const val KEY_REST_REF = "rest_reference_date"
private const val KEY_SHIFTS_JSON = "shifts_data_json"
private const val KEY_HISTORY_JSON = "history_data_json"

data class ShiftSegment(
    val start: String,
    val end: String,
    val location: String,
    val role: String
) {
    fun durationHours(): Double {
        if (start == "23:00" && end == "07:00") return 8.0
        fun toMinutes(v: String): Int {
            val parts = v.split(":")
            if (parts.size < 2) return 0
            return parts[0].toIntOrNull()?.times(60)?.plus(parts[1].toIntOrNull() ?: 0) ?: 0
        }
        val from = toMinutes(start)
        var to = toMinutes(end)
        if (to <= from) to += 1440
        return (to - from) / 60.0
    }
}

data class Shift(
    val date: LocalDate,
    val segments: List<ShiftSegment>,
    val isRestDay: Boolean = false,
    val isManualEdit: Boolean = false,
    val pdfName: String? = null,
    val dateMismatchWarning: String? = null
) {
    val totalHours: Double get() = if (isRestDay) 0.0 else segments.sumOf { it.durationHours() }
    val ordinaryHours: Double get() = if (isRestDay) 0.0 else minOf(7.0, totalHours)
    val overtimeHours: Double get() = if (isRestDay) 0.0 else maxOf(0.0, totalHours - 7.0)

    fun toJson(): JSONObject {
        val obj = JSONObject()
        obj.put("date", date.toString())
        obj.put("isRestDay", isRestDay)
        obj.put("isManualEdit", isManualEdit)
        obj.put("pdfName", pdfName ?: "")
        obj.put("warning", dateMismatchWarning ?: "")
        val segArray = JSONArray()
        segments.forEach { seg ->
            val s = JSONObject()
            s.put("start", seg.start)
            s.put("end", seg.end)
            s.put("location", seg.location)
            s.put("role", seg.role)
            segArray.put(s)
        }
        obj.put("segments", segArray)
        return obj
    }

    companion object {
        fun fromJson(obj: JSONObject): Shift {
            val date = LocalDate.parse(obj.getString("date"))
            val isRestDay = obj.optBoolean("isRestDay", false)
            val isManualEdit = obj.optBoolean("isManualEdit", false)
            val pdfName = obj.optString("pdfName").takeIf { it.isNotEmpty() }
            val warning = obj.optString("warning").takeIf { it.isNotEmpty() }
            val segList = mutableListOf<ShiftSegment>()
            val segArray = obj.optJSONArray("segments")
            if (segArray != null) {
                for (i in 0 until segArray.length()) {
                    val s = segArray.getJSONObject(i)
                    segList.add(
                        ShiftSegment(
                            start = s.getString("start"),
                            end = s.getString("end"),
                            location = s.optString("location", ""),
                            role = s.optString("role", "")
                        )
                    )
                }
            }
            return Shift(date, segList, isRestDay, isManualEdit, pdfName, warning)
        }
    }
}

data class HistoryEntry(val timestamp: String, val description: String)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PDFBoxResourceLoader.init(applicationContext)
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

    var restRefStr by remember { mutableStateOf(prefs.getString(KEY_REST_REF, "2026-11-29") ?: "2026-11-29") }
    var restReference by remember { mutableStateOf(runCatching { LocalDate.parse(restRefStr) }.getOrDefault(LocalDate.of(2026, 11, 29))) }

    var shownMonth by remember { mutableStateOf(YearMonth.of(2026, 12)) }
    var settingsVisible by remember { mutableStateOf(false) }
    var historyVisible by remember { mutableStateOf(false) }
    var showEditDialog by remember { mutableStateOf<Shift?>(null) }
    var isNewShiftDialog by remember { mutableStateOf(false) }

    var shifts by remember { mutableStateOf(loadShifts(prefs)) }
    var historyLogs by remember { mutableStateOf(loadHistory(prefs)) }

    fun saveAllShifts(newList: List<Shift>) {
        shifts = newList
        val array = JSONArray()
        newList.forEach { array.put(it.toJson()) }
        prefs.edit().putString(KEY_SHIFTS_JSON, array.toString()).apply()
    }

    fun addHistory(log: String) {
        val time = java.time.LocalDateTime.now().format(DateTimeFormatter.ofPattern("dd/MM HH:mm"))
        val updated = listOf(HistoryEntry(time, log)) + historyLogs
        historyLogs = updated
        val array = JSONArray()
        updated.forEach {
            val o = JSONObject()
            o.put("time", it.timestamp)
            o.put("desc", it.description)
            array.put(o)
        }
        prefs.edit().putString(KEY_HISTORY_JSON, array.toString()).apply()
    }

    val filePickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        uri?.let {
            val fileName = getFileName(context, uri) ?: "turno_${System.currentTimeMillis()}.pdf"
            try {
                val extractedText = extractTextFromUri(context, uri)
                savePdfLocally(context, uri, fileName)
                val parsedShifts = parseTextOrPdf(extractedText, fileName)
                if (parsedShifts.isNotEmpty()) {
                    val map = shifts.associateBy { it.date }.toMutableMap()
                    parsedShifts.forEach { map[it.date] = it }
                    saveAllShifts(map.values.sortedBy { it.date })
                    addHistory("Importato PDF ${fileName}: ${parsedShifts.size} turni caricati.")
                    Toast.makeText(context, "Importati ${parsedShifts.size} turni e archiviato PDF", Toast.LENGTH_LONG).show()
                } else {
                    Toast.makeText(context, "Nessun turno estratto dal PDF selezionato", Toast.LENGTH_LONG).show()
                }
            } catch (e: Exception) {
                Toast.makeText(context, "Errore nella lettura del PDF: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    val monthShifts = shifts.filter { YearMonth.from(it.date) == shownMonth }
    val total = monthShifts.sumOf { it.totalHours }
    val ordinary = monthShifts.sumOf { it.ordinaryHours }
    val overtime = monthShifts.sumOf { it.overtimeHours }

    MaterialTheme(colorScheme = lightColorScheme(primary = Navy, secondary = Teal, background = Background)) {
        Scaffold(
            containerColor = Background,
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            when {
                                settingsVisible -> "Impostazioni"
                                historyVisible -> "Storico Modifiche"
                                else -> "Turni Securpol"
                            },
                            fontWeight = FontWeight.Bold
                        )
                    },
                    actions = {
                        IconButton(onClick = { historyVisible = !historyVisible; settingsVisible = false }) {
                            Icon(Icons.Default.History, contentDescription = "Storico")
                        }
                        IconButton(onClick = {
                            settingsVisible = !settingsVisible
                            historyVisible = false
                            emailDraft = senderEmail
                            savedMessage = false
                        }) { Icon(Icons.Default.Settings, contentDescription = "Impostazioni") }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Background)
                )
            },
            floatingActionButton = {
                if (!settingsVisible && !historyVisible) {
                    FloatingActionButton(
                        onClick = {
                            isNewShiftDialog = true
                            showEditDialog = Shift(date = LocalDate.now(), segments = emptyList())
                        },
                        containerColor = Teal,
                        contentColor = Color.White
                    ) {
                        Icon(Icons.Default.Add, contentDescription = "Aggiungi Turno")
                    }
                }
            }
        ) { padding ->
            when {
                historyVisible -> {
                    Column(
                        Modifier.padding(padding).padding(16.dp).fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text("Registro Storico Correzioni", style = MaterialTheme.typography.titleMedium)
                        if (historyLogs.isEmpty()) {
                            Text("Nessuna modifica o importazione registrata finora.")
                        } else {
                            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(historyLogs) { h ->
                                    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = CardBg)) {
                                        Column(Modifier.padding(12.dp)) {
                                            Text(h.timestamp, style = MaterialTheme.typography.labelSmall, color = Color.Gray)
                                            Text(h.description, style = MaterialTheme.typography.bodyMedium)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                settingsVisible -> {
                    Column(
                        Modifier.padding(padding).padding(20.dp).fillMaxSize().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Text("Configurazione Aziendale & Gmail", style = MaterialTheme.typography.headlineSmall)
                        OutlinedTextField(
                            value = emailDraft,
                            onValueChange = { emailDraft = it; savedMessage = false },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text("Email mittente turni") }
                        )
                        Button(
                            onClick = {
                                val cleaned = emailDraft.trim()
                                if (cleaned.contains("@")) {
                                    senderEmail = cleaned
                                    prefs.edit().putString(KEY_SENDER, cleaned).apply()
                                    savedMessage = true
                                    addHistory("Modificato indirizzo mittente in: $cleaned")
                                }
                            },
                            enabled = emailDraft.trim().contains("@")
                        ) { Text("Salva Indirizzo") }

                        if (savedMessage) Text("Indirizzo salvato: $senderEmail", color = Teal)

                        Divider()
                        Text("Ciclo Riposi (5 Lavoro + 1 Riposo)", style = MaterialTheme.typography.titleMedium)
                        Text("Imposta una data di riposo certa per calcolare i riposi teorici ciclici.")
                        OutlinedTextField(
                            value = restRefStr,
                            onValueChange = { restRefStr = it },
                            label = { Text("Data di Riposo di Riferimento (YYYY-MM-DD)") },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Button(onClick = {
                            runCatching { LocalDate.parse(restRefStr) }.onSuccess {
                                restReference = it
                                prefs.edit().putString(KEY_REST_REF, it.toString()).apply()
                                addHistory("Nuova data riposo di riferimento: $it")
                                Toast.makeText(context, "Data riposo salvata: $it", Toast.LENGTH_SHORT).show()
                            }.onFailure {
                                Toast.makeText(context, "Formato data non valido (usa YYYY-MM-DD)", Toast.LENGTH_SHORT).show()
                            }
                        }) { Text("Aggiorna Riferimento Riposi") }

                        Divider()
                        Text("Strumenti & Importazione Manuale PDF", style = MaterialTheme.typography.titleMedium)
                        Button(
                            onClick = { filePickerLauncher.launch("application/pdf") },
                            colors = ButtonDefaults.buttonColors(containerColor = Navy)
                        ) {
                            Icon(Icons.Default.UploadFile, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("Carica File PDF Turni")
                        }
                    }
                }
                else -> {
                    Column(
                        Modifier.padding(padding).padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                shownMonth.format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ITALIAN)).replaceFirstChar { it.uppercase() },
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold
                            )
                            Row {
                                TextButton(onClick = { shownMonth = shownMonth.minusMonths(1) }) { Text("‹", fontSize = 22.sp) }
                                TextButton(onClick = { shownMonth = shownMonth.plusMonths(1) }) { Text("›", fontSize = 22.sp) }
                            }
                        }

                        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Navy)) {
                            Column(Modifier.padding(18.dp)) {
                                Text("Totale Ore del Mese", color = Color.White.copy(alpha = .75f))
                                Text("%.1f ore".format(Locale.ITALIAN, total), color = Color.White, style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
                                Spacer(Modifier.height(8.dp))
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text("Ordinarie: %.1f h".format(Locale.ITALIAN, ordinary), color = Color.White)
                                    Text("Straordinario: %.1f h".format(Locale.ITALIAN, overtime), color = Teal, fontWeight = FontWeight.Bold)
                                }
                            }
                        }

                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("Turni Registrati", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            OutlinedButton(onClick = { filePickerLauncher.launch("application/pdf") }) {
                                Icon(Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Importa PDF", fontSize = 12.sp)
                            }
                        }

                        if (monthShifts.isEmpty()) {
                            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = CardBg)) {
                                Column(Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text("Nessun turno registrato per questo mese.", fontWeight = FontWeight.SemiBold)
                                    Spacer(Modifier.height(4.dp))
                                    Text("Usa il tasto '+' in basso per aggiungere un turno o premi 'Importa PDF'.", style = MaterialTheme.typography.bodySmall, color = Color.Gray)
                                }
                            }
                        } else {
                            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(monthShifts.sortedBy { it.date }) { shift ->
                                    val isTheoreticalRest = isTheoreticalRestDay(shift.date, restReference)
                                    Card(
                                        Modifier.fillMaxWidth().clickable {
                                            isNewShiftDialog = false
                                            showEditDialog = shift
                                        },
                                        colors = CardDefaults.cardColors(containerColor = CardBg)
                                    ) {
                                        Column(Modifier.padding(12.dp)) {
                                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                                Text(
                                                    "${shift.date.format(DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", Locale.ITALIAN))}",
                                                    style = MaterialTheme.typography.titleMedium,
                                                    fontWeight = FontWeight.Bold
                                                )
                                                if (shift.isManualEdit) {
                                                    Text("Modificato", style = MaterialTheme.typography.labelSmall, color = Teal)
                                                }
                                            }

                                            if (shift.dateMismatchWarning != null) {
                                                Text("⚠️ ${shift.dateMismatchWarning}", color = WarningRed, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                            }

                                            if (shift.isRestDay) {
                                                Text("TURNO DI RIPOSO", color = Teal, fontWeight = FontWeight.Bold, modifier = Modifier.padding(vertical = 4.dp))
                                            } else {
                                                shift.segments.forEach { seg ->
                                                    Text("• ${seg.start} – ${seg.end} | ${seg.role} (${seg.location})", style = MaterialTheme.typography.bodyMedium)
                                                }
                                                Spacer(Modifier.height(4.dp))
                                                Text(
                                                    "Totale: %.1f h  (Ord. %.1f h | Straord. %.1f h)".format(Locale.ITALIAN, shift.totalHours, shift.ordinaryHours, shift.overtimeHours),
                                                    style = MaterialTheme.typography.bodySmall,
                                                    fontWeight = FontWeight.SemiBold
                                                )
                                            }

                                            if (isTheoreticalRest && !shift.isRestDay) {
                                                Text("ℹ️ Giorno di riposo teorico da ciclo 5+1", style = MaterialTheme.typography.labelSmall, color = Color.Gray)
                                            }

                                            shift.pdfName?.let {
                                                Text("Archiviato in locale: $it", style = MaterialTheme.typography.labelSmall, color = Color.Gray)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            showEditDialog?.let { editingShift ->
                ShiftEditDialog(
                    initialShift = editingShift,
                    isNew = isNewShiftDialog,
                    onDismiss = { showEditDialog = null },
                    onSave = { updatedShift ->
                        val map = shifts.associateBy { it.date }.toMutableMap()
                        map[updatedShift.date] = updatedShift
                        saveAllShifts(map.values.sortedBy { it.date })
                        val action = if (isNewShiftDialog) "Aggiunto" else "Modificato"
                        addHistory("$action turno del ${updatedShift.date}")
                        showEditDialog = null
                    },
                    onDelete = { dateToDelete ->
                        val updated = shifts.filterNot { it.date == dateToDelete }
                        saveAllShifts(updated)
                        addHistory("Eliminato turno del $dateToDelete")
                        showEditDialog = null
                    }
                )
            }
        }
    }
}

@Composable
fun ShiftEditDialog(
    initialShift: Shift,
    isNew: Boolean,
    onDismiss: () -> Unit,
    onSave: (Shift) -> Unit,
    onDelete: (LocalDate) -> Unit
) {
    var dateText by remember { mutableStateOf(initialShift.date.toString()) }
    var isRestDay by remember { mutableStateOf(initialShift.isRestDay) }
    var startText by remember { mutableStateOf(initialShift.segments.firstOrNull()?.start ?: "07:00") }
    var endText by remember { mutableStateOf(initialShift.segments.firstOrNull()?.end ?: "15:00") }
    var locationText by remember { mutableStateOf(initialShift.segments.firstOrNull()?.location ?: "PO S. PAOLO") }
    var roleText by remember { mutableStateOf(initialShift.segments.firstOrNull()?.role ?: "VIGILANZA FISSA") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isNew) "Nuovo Turno" else "Modifica Turno") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    value = dateText,
                    onValueChange = { dateText = it },
                    label = { Text("Data (YYYY-MM-DD)") },
                    singleLine = true
                )

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = isRestDay, onCheckedChange = { isRestDay = it })
                    Text("Turno di Riposo")
                }

                if (!isRestDay) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(value = startText, onValueChange = { startText = it }, label = { Text("Inizio (HH:mm)") }, modifier = Modifier.weight(1f))
                        OutlinedTextField(value = endText, onValueChange = { endText = it }, label = { Text("Fine (HH:mm)") }, modifier = Modifier.weight(1f))
                    }
                    OutlinedTextField(value = roleText, onValueChange = { roleText = it }, label = { Text("Mansione/Tipologia") })
                    OutlinedTextField(value = locationText, onValueChange = { locationText = it }, label = { Text("Presidio/Obiettivo") })
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                val parsedDate = runCatching { LocalDate.parse(dateText) }.getOrNull()
                if (parsedDate != null) {
                    val segments = if (isRestDay) emptyList() else listOf(ShiftSegment(startText, endText, locationText, roleText))
                    val updated = Shift(
                        date = parsedDate,
                        segments = segments,
                        isRestDay = isRestDay,
                        isManualEdit = true,
                        pdfName = initialShift.pdfName
                    )
                    onSave(updated)
                }
            }) { Text("Salva") }
        },
        dismissButton = {
            Row {
                if (!isNew) {
                    TextButton(onClick = { onDelete(initialShift.date) }) {
                        Text("Elimina", color = WarningRed)
                    }
                }
                TextButton(onClick = onDismiss) { Text("Annulla") }
            }
        }
    )
}

fun isTheoreticalRestDay(date: LocalDate, referenceRestDate: LocalDate): Boolean {
    val daysBetween = ChronoUnit.DAYS.between(referenceRestDate, date)
    val rem = daysBetween % 6
    return if (rem >= 0) rem == 0L else rem == -5L || rem == 0L
}

fun extractTextFromUri(context: Context, uri: Uri): String {
    return context.contentResolver.openInputStream(uri)?.use { stream ->
        val doc = PDDocument.load(stream)
        val stripper = PDFTextStripper()
        val text = stripper.getText(doc)
        doc.close()
        text
    } ?: ""
}

fun savePdfLocally(context: Context, uri: Uri, fileName: String) {
    val archiveDir = File(context.filesDir, "pdf_archive")
    if (!archiveDir.exists()) archiveDir.mkdirs()
    val destFile = File(archiveDir, fileName)
    context.contentResolver.openInputStream(uri)?.use { input ->
        FileOutputStream(destFile).use { output ->
            input.copyTo(output)
        }
    }
}

fun getFileName(context: Context, uri: Uri): String? {
    var result: String? = null
    if (uri.scheme == "content") {
        val cursor = context.contentResolver.query(uri, null, null, null, null)
        cursor?.use { c ->
            if (c.moveToFirst()) {
                val index = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (index != -1) result = c.getString(index)
            }
        }
    }
    return result ?: uri.path?.let { File(it).name }
}

fun parseTextOrPdf(rawText: String, fileName: String): List<Shift> {
    val shifts = mutableListOf<Shift>()
    val lines = rawText.lines().map { it.trim() }.filter { it.isNotEmpty() }

    val datePattern = Regex("""(\d{2}/\d{2}/\d{2,4})""")
    val timePattern = Regex("""(\d{1,2}[.,:]\d{2})""")

    var i = 0
    while (i < lines.size) {
        val line = lines[i]
        val dateMatch = datePattern.find(line)
        if (dateMatch != null) {
            val dateStr = dateMatch.value
            val parsedDate = parseItalianDate(dateStr)
            if (parsedDate != null) {
                var dayOfWeekStr: String? = null
                if (i + 1 < lines.size) {
                    val nextLine = lines[i + 1].uppercase()
                    if (listOf("LUN", "MAR", "MER", "GIO", "VEN", "SAB", "DOM").any { nextLine.contains(it) }) {
                        dayOfWeekStr = nextLine
                    }
                }

                var warning: String? = null
                dayOfWeekStr?.let {
                    val expectedDow = getDayOfWeekFromAbbr(it)
                    if (expectedDow != null && parsedDate.dayOfWeek != expectedDow) {
                        warning = "Incongruenza: $dateStr è ${parsedDate.dayOfWeek}, ma il PDF indica $it"
                    }
                }

                val fullContext = lines.drop(i).take(6).joinToString(" ").uppercase()
                if (fullContext.contains("TURNO DI RIPOSO") || fullContext.contains("RIPOSO")) {
                    shifts.add(Shift(date = parsedDate, segments = emptyList(), isRestDay = true, pdfName = fileName, dateMismatchWarning = warning))
                } else {
                    val times = timePattern.findAll(fullContext).map { it.value.replace(",", ":").replace(".", ":") }.toList()
                    if (times.size >= 2) {
                        val start = formatTime(times[0])
                        val end = formatTime(times[1])
                        val segment = ShiftSegment(start = start, end = end, location = "Azienda / Presidio", role = "VIGILANZA FISSA")
                        shifts.add(Shift(date = parsedDate, segments = listOf(segment), isRestDay = false, pdfName = fileName, dateMismatchWarning = warning))
                    }
                }
            }
        }
        i++
    }
    return shifts
}

private fun parseItalianDate(str: String): LocalDate? {
    val p = str.split("/")
    if (p.size < 3) return null
    val day = p[0].toIntOrNull() ?: return null
    val month = p[1].toIntOrNull() ?: return null
    var year = p[2].toIntOrNull() ?: return null
    if (year < 100) year += 2000
    return runCatching { LocalDate.of(year, month, day) }.getOrNull()
}

private fun formatTime(t: String): String {
    val p = t.split(":")
    val h = p[0].padStart(2, '0')
    val m = p.getOrElse(1) { "00" }.padEnd(2, '0')
    return "$h:$m"
}

private fun getDayOfWeekFromAbbr(abbr: String): DayOfWeek? {
    return when {
        abbr.contains("LUN") -> DayOfWeek.MONDAY
        abbr.contains("MAR") -> DayOfWeek.TUESDAY
        abbr.contains("MER") -> DayOfWeek.WEDNESDAY
        abbr.contains("GIO") -> DayOfWeek.THURSDAY
        abbr.contains("VEN") -> DayOfWeek.FRIDAY
        abbr.contains("SAB") -> DayOfWeek.SATURDAY
        abbr.contains("DOM") -> DayOfWeek.SUNDAY
        else -> null
    }
}

private fun loadShifts(prefs: android.content.SharedPreferences): List<Shift> {
    val raw = prefs.getString(KEY_SHIFTS_JSON, null) ?: return emptyList()
    val list = mutableListOf<Shift>()
    return try {
        val array = JSONArray(raw)
        for (i in 0 until array.length()) {
            list.add(Shift.fromJson(array.getJSONObject(i)))
        }
        list
    } catch (e: Exception) {
        emptyList()
    }
}

private fun loadHistory(prefs: android.content.SharedPreferences): List<HistoryEntry> {
    val raw = prefs.getString(KEY_HISTORY_JSON, null) ?: return emptyList()
    val list = mutableListOf<HistoryEntry>()
    return try {
        val array = JSONArray(raw)
        for (i in 0 until array.length()) {
            val obj = array.getJSONObject(i)
            list.add(HistoryEntry(obj.getString("time"), obj.getString("desc")))
        }
        list
    } catch (e: Exception) {
        emptyList()
    }
}
