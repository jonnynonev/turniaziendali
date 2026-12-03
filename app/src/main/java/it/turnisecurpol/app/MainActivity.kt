package it.turnisecurpol.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Login
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.auth.api.signin.GoogleSignInAccount
import com.google.android.gms.auth.api.signin.GoogleSignInOptions
import com.google.android.gms.common.api.Scope
import com.google.api.client.googleapis.extensions.android.gms.auth.GoogleAccountCredential
import com.google.api.client.http.javanet.NetHttpTransport
import com.google.api.client.json.gson.GsonFactory
import com.google.api.services.gmail.Gmail
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.google.api.services.gmail.model.MessagePart
import com.google.api.services.gmail.GmailScopes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Collections
import java.util.Locale

private val Navy = Color(0xFF17243A)
private val Teal = Color(0xFF2CB7A5)
private val Background = Color(0xFFF3F6FA)
private val CardBg = Color(0xFFFFFFFF)
private val WarningRed = Color(0xFFD32F2F)

private const val PREFS = "turni_settings"
private const val KEY_SENDER = "sender_email"
private const val KEY_RECEIVER = "receiver_email"
private const val KEY_REST_REF = "rest_reference_date"
private const val KEY_SHIFTS_JSON = "shifts_data_json"
private const val KEY_HISTORY_JSON = "history_data_json"
private const val KEY_IMPORTED_FILES_JSON = "imported_inbox_files_json"
private const val KEY_PDF_FOLDER_URI = "pdf_folder_uri"

private const val KEY_COLOR_MORNING = "color_morning"
private const val KEY_COLOR_AFTERNOON = "color_afternoon"
private const val KEY_COLOR_NIGHT = "color_night"
private const val KEY_COLOR_REST = "color_rest"

private val ColorPaletteOptions = listOf(
    "Giallo" to 0xFFFFEB3B,
    "Rosso" to 0xFFEF5350,
    "Blu" to 0xFF42A5F5,
    "Verde" to 0xFF66BB6A,
    "Arancione" to 0xFFFFA726,
    "Viola" to 0xFFAB47BC,
    "Azzurro" to 0xFF26C6DA
)

enum class DayCategory {
    MORNING, AFTERNOON, NIGHT, REST_OR_LEAVE, NONE
}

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

    fun startHour(): Int {
        return start.split(":").firstOrNull()?.toIntOrNull() ?: 7
    }
}

data class Shift(
    val date: LocalDate,
    val segments: List<ShiftSegment>,
    val isRestDay: Boolean = false,
    val dayType: String = if (isRestDay) "RIPOSO" else "TURNO",
    val isManualEdit: Boolean = false,
    val pdfName: String? = null,
    val dateMismatchWarning: String? = null
) {
    val isLeaveOrRest: Boolean
        get() = isRestDay || dayType == "RIPOSO" || dayType == "PERMESSO" || dayType == "MALATTIA"

    val totalHours: Double get() = if (isLeaveOrRest) 0.0 else segments.sumOf { it.durationHours() }
    val ordinaryHours: Double get() = if (isLeaveOrRest) 0.0 else minOf(7.0, totalHours)
    val overtimeHours: Double get() = if (isLeaveOrRest) 0.0 else maxOf(0.0, totalHours - 7.0)

    fun primaryCategory(): DayCategory {
        if (isLeaveOrRest) return DayCategory.REST_OR_LEAVE
        if (segments.isEmpty()) return DayCategory.NONE
        val first = segments.first()
        if (first.start == "23:00" && first.end == "07:00") return DayCategory.NIGHT
        val h = first.startHour()
        return when {
            h < 12 -> DayCategory.MORNING
            h < 20 -> DayCategory.AFTERNOON
            else -> DayCategory.NIGHT
        }
    }

    fun toJson(): JSONObject {
        val obj = JSONObject()
        obj.put("date", date.toString())
        obj.put("isRestDay", isRestDay)
        obj.put("dayType", dayType)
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
            val dayType = obj.optString("dayType").takeIf { it.isNotEmpty() }
                ?: if (isRestDay) "RIPOSO" else "TURNO"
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
            return Shift(date, segList, isRestDay, dayType, isManualEdit, pdfName, warning)
        }
    }
}

data class HistoryEntry(val timestamp: String, val description: String)

private enum class AppScreen {
    SHIFTS, CALENDAR, HISTORY, SETTINGS
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        PDFBoxResourceLoader.init(applicationContext)

        setContent {
            TurniSecurpolApp(applicationContext, this)
        }
    }
}

private fun extractPdfText(bytes: ByteArray): String {
    return ByteArrayInputStream(bytes).use { input ->
        PDDocument.load(input).use { document ->
            PDFTextStripper().getText(document)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TurniSecurpolApp(context: Context, activity: ComponentActivity) {
    val prefs = remember { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }
    val coroutineScope = rememberCoroutineScope()

    var senderEmail by remember {
        mutableStateOf(prefs.getString(KEY_SENDER, "turnazione_securpol2@securpolpuglia.it") ?: "")
    }
    var emailDraft by remember { mutableStateOf(senderEmail) }

    var receiverEmail by remember {
        mutableStateOf(prefs.getString(KEY_RECEIVER, "") ?: "")
    }
    var receiverDraft by remember { mutableStateOf(receiverEmail) }

    var savedMessage by remember { mutableStateOf<String?>(null) }
    var googleAccount by remember { mutableStateOf<GoogleSignInAccount?>(GoogleSignIn.getLastSignedInAccount(context)) }
    var isSyncingGmail by remember { mutableStateOf(false) }
    var pdfFolderUri by remember {
    mutableStateOf(prefs.getString(KEY_PDF_FOLDER_URI, null))
}

    var restRefStr by remember { mutableStateOf(prefs.getString(KEY_REST_REF, "2026-11-29") ?: "2026-11-29") }
    var restReference by remember {
        mutableStateOf(runCatching { LocalDate.parse(restRefStr) }.getOrDefault(LocalDate.of(2026, 11, 29)))
    }

    var morningColorHex by remember { mutableLongStateOf(prefs.getLong(KEY_COLOR_MORNING, 0xFFFFEB3B)) }
    var afternoonColorHex by remember { mutableLongStateOf(prefs.getLong(KEY_COLOR_AFTERNOON, 0xFFEF5350)) }
    var nightColorHex by remember { mutableLongStateOf(prefs.getLong(KEY_COLOR_NIGHT, 0xFF42A5F5)) }
    var restColorHex by remember { mutableLongStateOf(prefs.getLong(KEY_COLOR_REST, 0xFF66BB6A)) }

    var shownMonth by remember { mutableStateOf(YearMonth.of(2026, 12)) }
    var currentScreen by remember { mutableStateOf(AppScreen.SHIFTS) }
    var showEditDialog by remember { mutableStateOf<Shift?>(null) }
    var isNewShiftDialog by remember { mutableStateOf(false) }

    var shifts by remember { mutableStateOf(loadShifts(prefs)) }
    var historyLogs by remember { mutableStateOf(loadHistory(prefs)) }
    var importedFiles by remember { mutableStateOf(loadImportedFiles(prefs)) }

    val googleSignInLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val task = GoogleSignIn.getSignedInAccountFromIntent(result.data)
        runCatching { task.result }.onSuccess { account ->
            googleAccount = account
            account.email?.let {
                receiverEmail = it
                receiverDraft = it
                prefs.edit().putString(KEY_RECEIVER, it).apply()
            }
            Toast.makeText(context, "Connessione Google riuscita: ${account.email}", Toast.LENGTH_SHORT).show()
        }.onFailure {
            Toast.makeText(context, "Autenticazione Google non riuscita: ${it.message}", Toast.LENGTH_LONG).show()
        }
    }

    val pdfFolderPickerLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.OpenDocumentTree()
) { uri ->
    if (uri != null) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or
            Intent.FLAG_GRANT_WRITE_URI_PERMISSION

        runCatching {
            context.contentResolver.takePersistableUriPermission(uri, flags)
        }.onSuccess {
            pdfFolderUri = uri.toString()
            prefs.edit().putString(KEY_PDF_FOLDER_URI, uri.toString()).apply()
            Toast.makeText(context, "Cartella PDF salvata correttamente", Toast.LENGTH_LONG).show()
        }.onFailure {
            Toast.makeText(context, "Errore nel salvataggio della cartella: ${it.message}", Toast.LENGTH_LONG).show()
        }
    }
}
    
    fun requestGoogleSignIn() {
        val gso = GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
            .requestEmail()
            .requestScopes(Scope(GmailScopes.GMAIL_READONLY))
            .build()
        val client = GoogleSignIn.getClient(activity, gso)
        googleSignInLauncher.launch(client.signInIntent)
    }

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

    fun markFileImported(name: String) {
        val updated = importedFiles + name
        importedFiles = updated
        prefs.edit().putString(KEY_IMPORTED_FILES_JSON, JSONArray(updated).toString()).apply()
    }

    fun collectPdfParts(part: MessagePart): List<MessagePart> {
    val result = mutableListOf<MessagePart>()

    if (part.filename?.endsWith(".pdf", ignoreCase = true) == true) {
        result.add(part)
    }

    part.parts.orEmpty().forEach { child ->
        result.addAll(collectPdfParts(child))
    }

    return result
}
    
    fun syncGmailDirectly() {
        val acct = googleAccount
        if (acct == null) {
            Toast.makeText(context, "Prima connetti l'account Google nelle Impostazioni", Toast.LENGTH_SHORT).show()
            return
        }

        isSyncingGmail = true
        coroutineScope.launch(Dispatchers.IO) {
            try {
                val credential = GoogleAccountCredential.usingOAuth2(
                    context,
                    Collections.singleton(GmailScopes.GMAIL_READONLY)
                ).setSelectedAccountName(acct.email)

                val service = Gmail.Builder(
                    NetHttpTransport(),
                    GsonFactory.getDefaultInstance(),
                    credential
                ).setApplicationName("Turni Securpol").build()

                val query = "from:$senderEmail subject:\"Stampa servizi per dipendente\""
                val response = service.users().messages().list("me").setQ(query).execute()
                val messages = response.messages.orEmpty()

                if (messages.isEmpty()) {
                    withContext(Dispatchers.Main) {
                        isSyncingGmail = false
                        Toast.makeText(context, "Nessun messaggio trovato da $senderEmail", Toast.LENGTH_LONG).show()
                    }
                    return@launch
                }

                val map = shifts.associateBy { it.date }.toMutableMap()
                var newShiftsCount = 0

                messages.forEach { msgSummary ->
                    val fullMsg = service.users().messages().get("me", msgSummary.id).execute()
                    val parts = collectPdfParts(fullMsg.payload)
                    parts.forEach { part ->
                        if (part.filename != null && part.filename.endsWith(".pdf", ignoreCase = true)) {
                            val attachmentId = part.body.attachmentId
                            if (attachmentId != null && part.filename !in importedFiles) {
                                val attach = service.users().messages().attachments()
                                    .get("me", msgSummary.id, attachmentId).execute()
                                val bytes = attach.decodeData()
                                val textContent = runCatching { extractPdfText(bytes) }.getOrDefault("")
                                addHistory("TESTO PDF ${part.filename}: ${textContent.take(3000)}")

                                val parsed = parseTextOrPdf(textContent, part.filename)
                                parsed.forEach { shift ->
                                    val wasTheoreticalRest = isTheoreticalRestDay(shift.date, restReference)
                                    if (wasTheoreticalRest && !shift.isLeaveOrRest) {
                                        addHistory("Attenzione ${shift.date}: riposo 5+1 sostituito da turno da Gmail (${part.filename})")
                                    }
                                    val existing = map[shift.date]

                                    val mergedShift = when {
                                        existing == null -> shift

                                        existing.isLeaveOrRest && !shift.isLeaveOrRest -> shift
    
                                        !existing.isLeaveOrRest && !shift.isLeaveOrRest -> {
                                            existing.copy(
                                                segments = (existing.segments + shift.segments).distinct(),
                                                pdfName = shift.pdfName ?: existing.pdfName,
                                                dateMismatchWarning = shift.dateMismatchWarning ?: existing.dateMismatchWarning,
                                                isRestDay = false,
                                                dayType = "TURNO"
                                            )
                                    }

                                    else -> shift
                                }

                                    map[shift.date] = mergedShift
                                    newShiftsCount++
                                }
                                if (parsed.isNotEmpty()) {
                                markFileImported(part.filename)
                                } else {
                                addHistory("Attenzione: nessun turno riconosciuto nel PDF ${part.filename}. Allegato non contrassegnato come importato.")
                        }
                                addHistory("Sincronizzato da Gmail: allegato ${part.filename} (${parsed.size} turni)")
                            }
                        }
                    }
                }

                withContext(Dispatchers.Main) {
                    saveAllShifts(map.values.sortedBy { it.date })
                    isSyncingGmail = false
                    Toast.makeText(context, "Sincronizzazione Gmail completata: $newShiftsCount turni aggiornati!", Toast.LENGTH_LONG).show()
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    isSyncingGmail = false
                    Toast.makeText(context, "Errore durante la sincronizzazione Gmail: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    val monthShifts = shifts.filter { YearMonth.from(it.date) == shownMonth }
    val total = monthShifts.sumOf { it.totalHours }
    val ordinary = monthShifts.sumOf { it.ordinaryHours }
    val overtime = monthShifts.sumOf { it.overtimeHours }

    fun colorForCategory(category: DayCategory): Color {
        return when (category) {
            DayCategory.MORNING -> Color(morningColorHex)
            DayCategory.AFTERNOON -> Color(afternoonColorHex)
            DayCategory.NIGHT -> Color(nightColorHex)
            DayCategory.REST_OR_LEAVE -> Color(restColorHex)
            DayCategory.NONE -> Color.Transparent
        }
    }

    MaterialTheme(colorScheme = lightColorScheme(primary = Navy, secondary = Teal, background = Background)) {
        Scaffold(
            containerColor = Background,
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            when (currentScreen) {
                                AppScreen.SHIFTS -> "Turni Securpol"
                                AppScreen.CALENDAR -> "Calendario Turni"
                                AppScreen.HISTORY -> "Storico Modifiche"
                                AppScreen.SETTINGS -> "Impostazioni"
                            },
                            fontWeight = FontWeight.Bold
                        )
                    },
                    actions = {
                        IconButton(onClick = {
                            currentScreen = if (currentScreen == AppScreen.CALENDAR) AppScreen.SHIFTS else AppScreen.CALENDAR
                        }) {
                            Icon(Icons.Default.CalendarMonth, contentDescription = "Calendario")
                        }
                        IconButton(onClick = {
                            currentScreen = if (currentScreen == AppScreen.HISTORY) AppScreen.SHIFTS else AppScreen.HISTORY
                        }) {
                            Icon(Icons.Default.History, contentDescription = "Storico")
                        }
                        IconButton(onClick = {
                            if (currentScreen == AppScreen.SETTINGS) {
                                currentScreen = AppScreen.SHIFTS
                            } else {
                                currentScreen = AppScreen.SETTINGS
                                emailDraft = senderEmail
                                receiverDraft = receiverEmail
                                savedMessage = null
                            }
                        }) {
                            Icon(Icons.Default.Settings, contentDescription = "Impostazioni")
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Background)
                )
            },
            floatingActionButton = {
                if (currentScreen == AppScreen.SHIFTS || currentScreen == AppScreen.CALENDAR) {
                    FloatingActionButton(
                        onClick = {
                            isNewShiftDialog = true
                            showEditDialog = Shift(date = shownMonth.atDay(1), segments = emptyList())
                        },
                        containerColor = Teal,
                        contentColor = Color.White
                    ) {
                        Icon(Icons.Default.Add, contentDescription = "Aggiungi Turno")
                    }
                }
            }
        ) { padding ->
            when (currentScreen) {
                AppScreen.HISTORY -> {
                    Column(
                        Modifier.padding(padding).padding(16.dp).fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text("Registro Storico Correzioni", style = MaterialTheme.typography.titleMedium)
                        if (historyLogs.isEmpty()) {
                            Text("Nessuna modifica o sincronizzazione registrata finora.")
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

                AppScreen.CALENDAR -> {
                    CalendarPanel(
                        modifier = Modifier.padding(padding),
                        shownMonth = shownMonth,
                        onMonthChange = { shownMonth = it },
                        shifts = shifts,
                        restReference = restReference,
                        colorForCategory = ::colorForCategory,
                        isSyncing = isSyncingGmail,
                        onSyncGmail = ::syncGmailDirectly,
                        onDayClick = { date ->
                            val existing = shifts.find { it.date == date }
                            if (existing != null) {
                                isNewShiftDialog = false
                                showEditDialog = existing
                            } else {
                                isNewShiftDialog = true
                                val isRest = isTheoreticalRestDay(date, restReference)
                                showEditDialog = Shift(
                                    date = date,
                                    segments = emptyList(),
                                    isRestDay = isRest,
                                    dayType = if (isRest) "RIPOSO" else "TURNO"
                                )
                            }
                        }
                    )
                }

                AppScreen.SETTINGS -> {
                    Column(
                        Modifier.padding(padding).padding(20.dp).fillMaxSize().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Text("Autenticazione & Sincronizzazione Gmail", style = MaterialTheme.typography.headlineSmall)

                        if (googleAccount == null) {
                            Button(
                                onClick = ::requestGoogleSignIn,
                                colors = ButtonDefaults.buttonColors(containerColor = Navy),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Default.Login, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text("Connetti Account Google Gmail")
                            }
                        } else {
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(containerColor = CardBg)
                            ) {
                                Row(
                                    modifier = Modifier.padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.Default.CheckCircle, contentDescription = null, tint = Teal)
                                    Spacer(Modifier.width(10.dp))
                                    Column {
                                        Text("Connesso come:", style = MaterialTheme.typography.labelSmall, color = Color.Gray)
                                        Text(googleAccount?.email ?: "", fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }

                        Button(
                            onClick = ::syncGmailDirectly,
                            enabled = googleAccount != null && !isSyncingGmail,
                            colors = ButtonDefaults.buttonColors(containerColor = Teal),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text(if (isSyncingGmail) "Sincronizzazione in corso..." else "Sincronizza Email Gmail Ora")
                        }

                        Button(
                            onClick = { pdfFolderPickerLauncher.launch(null) },
                            colors = ButtonDefaults.buttonColors(containerColor = Navy),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                        Icon(Icons.Default.FolderOpen, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Scegli cartella PDF")
                        }

                        Text(
                            text = if (pdfFolderUri != null)
                                "Cartella PDF selezionata"
                            else
                        "Nessuna cartella PDF selezionata",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (pdfFolderUri != null) Teal else Color.Gray
                        )
                        
                        HorizontalDivider()
                        Text("Configurazione Email Mittente & Ricevitore", style = MaterialTheme.typography.titleMedium)

                        OutlinedTextField(
                            value = emailDraft,
                            onValueChange = { emailDraft = it; savedMessage = null },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text("Email mittente turni") }
                        )

                        OutlinedTextField(
                            value = receiverDraft,
                            onValueChange = { receiverDraft = it; savedMessage = null },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text("Email ricevitore (la tua email)") },
                            placeholder = { Text("es. nome.cognome@gmail.com") }
                        )

                        Button(
                            onClick = {
                                val cleanedSender = emailDraft.trim()
                                val cleanedReceiver = receiverDraft.trim()
                                if (cleanedSender.contains("@")) {
                                    senderEmail = cleanedSender
                                    prefs.edit().putString(KEY_SENDER, cleanedSender).apply()
                                }
                                receiverEmail = cleanedReceiver
                                prefs.edit().putString(KEY_RECEIVER, cleanedReceiver).apply()
                                savedMessage = "Salvato — Mittente: $senderEmail" +
                                    if (receiverEmail.isNotEmpty()) " | Ricevitore: $receiverEmail" else ""
                                addHistory("Aggiornate email: mittente=$senderEmail, ricevitore=$receiverEmail")
                            },
                            enabled = emailDraft.trim().contains("@")
                        ) {
                            Text("Salva Indirizzi Email")
                        }

                        savedMessage?.let { Text(it, color = Teal, fontWeight = FontWeight.SemiBold) }

                        HorizontalDivider()
                        Text("Ciclo Riposi (5 Lavoro + 1 Riposo)", style = MaterialTheme.typography.titleMedium)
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

                        HorizontalDivider()
                        Text("Colori Calendario", style = MaterialTheme.typography.titleMedium)
                        ColorSelectorRow("Mattine", morningColorHex) {
                            morningColorHex = it
                            prefs.edit().putLong(KEY_COLOR_MORNING, it).apply()
                        }
                        ColorSelectorRow("Pomeriggi", afternoonColorHex) {
                            afternoonColorHex = it
                            prefs.edit().putLong(KEY_COLOR_AFTERNOON, it).apply()
                        }
                        ColorSelectorRow("Notti", nightColorHex) {
                            nightColorHex = it
                            prefs.edit().putLong(KEY_COLOR_NIGHT, it).apply()
                        }
                        ColorSelectorRow("Riposi / Permessi / Malattia", restColorHex) {
                            restColorHex = it
                            prefs.edit().putLong(KEY_COLOR_REST, it).apply()
                        }
                    }
                }

                AppScreen.SHIFTS -> {
                    Column(
                        Modifier.padding(padding).padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                shownMonth.format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ITALIAN))
                                    .replaceFirstChar { it.uppercase() },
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
                                Text(
                                    "%.1f ore".format(Locale.ITALIAN, total),
                                    color = Color.White,
                                    style = MaterialTheme.typography.headlineLarge,
                                    fontWeight = FontWeight.Bold
                                )
                                Spacer(Modifier.height(8.dp))
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text("Ordinarie: %.1f h".format(Locale.ITALIAN, ordinary), color = Color.White)
                                    Text("Straordinario: %.1f h".format(Locale.ITALIAN, overtime), color = Teal, fontWeight = FontWeight.Bold)
                                }
                            }
                        }

                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Turni Registrati", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Button(
                                onClick = ::syncGmailDirectly,
                                enabled = googleAccount != null && !isSyncingGmail,
                                colors = ButtonDefaults.buttonColors(containerColor = Teal)
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Sincronizza Gmail", fontSize = 12.sp)
                            }
                        }

                        if (monthShifts.isEmpty()) {
                            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = CardBg)) {
                                Column(Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text("Nessun turno registrato per questo mese.", fontWeight = FontWeight.SemiBold)
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        "Premi 'Sincronizza Gmail' o '+' per inserire i turni.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Color.Gray
                                    )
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
                                                    shift.date.format(DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", Locale.ITALIAN)),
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

                                            if (shift.isLeaveOrRest) {
                                                val label = when (shift.dayType) {
                                                    "PERMESSO" -> "PERMESSO"
                                                    "MALATTIA" -> "MALATTIA"
                                                    else -> "TURNO DI RIPOSO"
                                                }
                                                Text(label, color = Teal, fontWeight = FontWeight.Bold, modifier = Modifier.padding(vertical = 4.dp))
                                            } else {
                                                shift.segments.forEach { seg ->
                                                    Text("• ${seg.start} – ${seg.end} | ${seg.role} (${seg.location})", style = MaterialTheme.typography.bodyMedium)
                                                }
                                                Spacer(Modifier.height(4.dp))
                                                Text(
                                                    "Totale: %.1f h  (Ord. %.1f h | Straord. %.1f h)".format(
                                                        Locale.ITALIAN, shift.totalHours, shift.ordinaryHours, shift.overtimeHours
                                                    ),
                                                    style = MaterialTheme.typography.bodySmall,
                                                    fontWeight = FontWeight.SemiBold
                                                )
                                            }

                                            if (isTheoreticalRest && !shift.isLeaveOrRest) {
                                                Text("⚠️ Riposo teorico 5+1 sostituito da turno", style = MaterialTheme.typography.labelSmall, color = WarningRed)
                                            } else if (isTheoreticalRest) {
                                                Text("✓ Riposo teorico confermato da ciclo 5+1", style = MaterialTheme.typography.labelSmall, color = Teal)
                                            }

                                            shift.pdfName?.let {
                                                Text("Fonte: $it", style = MaterialTheme.typography.labelSmall, color = Color.Gray)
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
                        addHistory("$action ${updatedShift.dayType.lowercase()} del ${updatedShift.date}")
                        showEditDialog = null
                    },
                    onDelete = { dateToDelete ->
                        val updated = shifts.filterNot { it.date == dateToDelete }
                        saveAllShifts(updated)
                        addHistory("Eliminato record del $dateToDelete")
                        showEditDialog = null
                    }
                )
            }
        }
    }
}

@Composable
fun CalendarPanel(
    modifier: Modifier = Modifier,
    shownMonth: YearMonth,
    onMonthChange: (YearMonth) -> Unit,
    shifts: List<Shift>,
    restReference: LocalDate,
    colorForCategory: (DayCategory) -> Color,
    isSyncing: Boolean,
    onSyncGmail: () -> Unit,
    onDayClick: (LocalDate) -> Unit
) {
    val shiftsByDate = remember(shifts) { shifts.associateBy { it.date } }
    val firstOfMonth = shownMonth.atDay(1)
    val daysInMonth = shownMonth.lengthOfMonth()
    val leadingEmptyDays = (firstOfMonth.dayOfWeek.value - 1).coerceAtLeast(0)

    Column(
        modifier = modifier.padding(horizontal = 14.dp, vertical = 8.dp).fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                shownMonth.format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ITALIAN))
                    .replaceFirstChar { it.uppercase() },
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { onMonthChange(shownMonth.minusMonths(1)) }) { Text("‹", fontSize = 22.sp) }
                TextButton(onClick = { onMonthChange(shownMonth.plusMonths(1)) }) { Text("›", fontSize = 22.sp) }
            }
        }

        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            LegendChip("Mattina", colorForCategory(DayCategory.MORNING))
            LegendChip("Pomeriggio", colorForCategory(DayCategory.AFTERNOON))
            LegendChip("Notte", colorForCategory(DayCategory.NIGHT))
            LegendChip("Riposo/Perm.", colorForCategory(DayCategory.REST_OR_LEAVE))
        }

        Row(Modifier.fillMaxWidth()) {
            listOf("LUN", "MAR", "MER", "GIO", "VEN", "SAB", "DOM").forEach { d ->
                Text(
                    d,
                    modifier = Modifier.weight(1f),
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = Color.Gray
                )
            }
        }

        val totalCells = leadingEmptyDays + daysInMonth
        val rows = (totalCells + 6) / 7

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (r in 0 until rows) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    for (c in 0 until 7) {
                        val cellIndex = r * 7 + c
                        val dayNum = cellIndex - leadingEmptyDays + 1
                        if (dayNum < 1 || dayNum > daysInMonth) {
                            Box(Modifier.weight(1f).height(52.dp))
                        } else {
                            val date = shownMonth.atDay(dayNum)
                            val shift = shiftsByDate[date]
                            val isTheoreticalRest = isTheoreticalRestDay(date, restReference)

                            val category = when {
                                shift != null -> shift.primaryCategory()
                                isTheoreticalRest -> DayCategory.REST_OR_LEAVE
                                else -> DayCategory.NONE
                            }

                            val bgColor = if (category == DayCategory.NONE) {
                                CardBg
                            } else {
                                colorForCategory(category).copy(alpha = 0.78f)
                            }

                            val borderColor = when {
                                shift != null && shift.dateMismatchWarning != null -> WarningRed
                                shift != null && isTheoreticalRest && !shift.isLeaveOrRest -> WarningRed
                                else -> Color.LightGray.copy(alpha = 0.5f)
                            }

                            val badgeText = when {
                                shift != null && shift.dayType == "PERMESSO" -> "PERM"
                                shift != null && shift.dayType == "MALATTIA" -> "MAL"
                                shift != null && shift.isLeaveOrRest -> "RIP"
                                shift != null && shift.segments.isNotEmpty() -> shift.segments.first().start.take(5)
                                isTheoreticalRest -> "5+1?"
                                else -> ""
                            }

                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(52.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(bgColor)
                                    .border(1.5.dp, borderColor, RoundedCornerShape(8.dp))
                                    .clickable { onDayClick(date) }
                                    .padding(4.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(
                                        dayNum.toString(),
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 14.sp,
                                        color = Navy
                                    )
                                    if (badgeText.isNotEmpty()) {
                                        Text(
                                            badgeText,
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = Navy
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = CardBg)) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Previsione Riposi (Ciclo 5+1)", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
                Text(
                    "• '5+1?' segnala i giorni di riposo teorici.",
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(Modifier.height(4.dp))
                Button(
                    onClick = onSyncGmail,
                    enabled = !isSyncing,
                    colors = ButtonDefaults.buttonColors(containerColor = Teal)
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (isSyncing) "Sincronizzando..." else "Sincronizza Gmail Ora", fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun LegendChip(label: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(
            Modifier
                .size(12.dp)
                .clip(CircleShape)
                .background(color)
                .border(1.dp, Color.Gray, CircleShape)
        )
        Text(label, fontSize = 10.sp, maxLines = 1)
    }
}

@Composable
private fun ColorSelectorRow(
    title: String,
    selectedHex: Long,
    onSelect: (Long) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ColorPaletteOptions.forEach { (_, hex) ->
                val isSelected = selectedHex == hex
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(Color(hex))
                        .border(
                            width = if (isSelected) 3.dp else 1.dp,
                            color = if (isSelected) Navy else Color.Gray,
                            shape = CircleShape
                        )
                        .clickable { onSelect(hex) }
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
    var selectedType by remember {
        mutableStateOf(
            when {
                initialShift.dayType == "PERMESSO" -> "PERMESSO"
                initialShift.dayType == "MALATTIA" -> "MALATTIA"
                initialShift.isRestDay || initialShift.dayType == "RIPOSO" -> "RIPOSO"
                else -> "TURNO"
            }
        )
    }
    var startText by remember { mutableStateOf(initialShift.segments.firstOrNull()?.start ?: "07:00") }
    var endText by remember { mutableStateOf(initialShift.segments.firstOrNull()?.end ?: "15:00") }
    var locationText by remember { mutableStateOf(initialShift.segments.firstOrNull()?.location ?: "PO S. PAOLO") }
    var roleText by remember { mutableStateOf(initialShift.segments.firstOrNull()?.role ?: "VIGILANZA FISSA") }

    val isLeaveOrRest = selectedType != "TURNO"

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isNew) "Nuovo Giorno / Turno" else "Modifica Giorno / Turno") },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.verticalScroll(rememberScrollState())
            ) {
                OutlinedTextField(
                    value = dateText,
                    onValueChange = { dateText = it },
                    label = { Text("Data (YYYY-MM-DD)") },
                    singleLine = true
                )

                Text("Tipologia giornata:", style = MaterialTheme.typography.labelMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("TURNO", "RIPOSO", "PERMESSO", "MALATTIA").forEach { type ->
                        FilterChip(
                            selected = selectedType == type,
                            onClick = { selectedType = type },
                            label = { Text(type.take(4), fontSize = 11.sp) }
                        )
                    }
                }

                if (!isLeaveOrRest) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = startText,
                            onValueChange = { startText = it },
                            label = { Text("Inizio (HH:mm)") },
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = endText,
                            onValueChange = { endText = it },
                            label = { Text("Fine (HH:mm)") },
                            modifier = Modifier.weight(1f)
                        )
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
                    val segments = if (isLeaveOrRest) emptyList() else listOf(ShiftSegment(startText, endText, locationText, roleText))
                    val updated = Shift(
                        date = parsedDate,
                        segments = segments,
                        isRestDay = selectedType == "RIPOSO",
                        dayType = selectedType,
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
                when {
                    fullContext.contains("PERMESSO") -> {
                        shifts.add(Shift(date = parsedDate, segments = emptyList(), isRestDay = false, dayType = "PERMESSO", pdfName = fileName, dateMismatchWarning = warning))
                    }
                    fullContext.contains("MALATTIA") -> {
                        shifts.add(Shift(date = parsedDate, segments = emptyList(), isRestDay = false, dayType = "MALATTIA", pdfName = fileName, dateMismatchWarning = warning))
                    }
                    fullContext.contains("TURNO DI RIPOSO") || fullContext.contains("RIPOSO") -> {
                        shifts.add(Shift(date = parsedDate, segments = emptyList(), isRestDay = true, dayType = "RIPOSO", pdfName = fileName, dateMismatchWarning = warning))
                    }
                    else -> {
                        val times = timePattern.findAll(fullContext).map { it.value.replace(",", ":").replace(".", ":") }.toList()
                        if (times.size >= 2) {
                            val start = formatTime(times[0])
                            val end = formatTime(times[1])
                            val segment = ShiftSegment(start = start, end = end, location = "Azienda / Presidio", role = "VIGILANZA FISSA")
                            shifts.add(Shift(date = parsedDate, segments = listOf(segment), isRestDay = false, dayType = "TURNO", pdfName = fileName, dateMismatchWarning = warning))
                        }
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

private fun loadImportedFiles(prefs: android.content.SharedPreferences): Set<String> {
    val raw = prefs.getString(KEY_IMPORTED_FILES_JSON, null) ?: return emptySet()
    return try {
        val array = JSONArray(raw)
        val set = mutableSetOf<String>()
        for (i in 0 until array.length()) {
            set.add(array.getString(i))
        }
        set
    } catch (e: Exception) {
        emptySet()
    }
}
