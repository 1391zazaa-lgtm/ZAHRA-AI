package com.zahra.ai

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

private val Red = Color(0xFF9E1B32)
private val Blue = Color(0xFF76C8F5)
private const val MAX_ATTACHMENT_BYTES = 8 * 1024 * 1024

data class Msg(val role: String, val text: String)

class MainActivity : ComponentActivity() {

    private var tts: TextToSpeech? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        tts = TextToSpeech(this) {
            if (it == TextToSpeech.SUCCESS) {
                tts?.language = Locale("fa", "IR")
            }
        }

        setContent {
            App { utterance ->
                tts?.speak(utterance, TextToSpeech.QUEUE_FLUSH, null, "zahra")
            }
        }
    }

    override fun onDestroy() {
        tts?.shutdown()
        super.onDestroy()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun App(speak: (String) -> Unit) {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("zahra", 0) }

    var server by remember { mutableStateOf(prefs.getString("server", "") ?: "") }
    var settings by remember { mutableStateOf(false) }
    var text by remember { mutableStateOf("") }
    var fileName by remember { mutableStateOf<String?>(null) }
    var fileMime by remember { mutableStateOf<String?>(null) }
    var fileData by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf("") }

    val chats = remember {
        mutableStateListOf(Msg("assistant", "سلام! من ZAHRA AI هستم. چطور می‌تونم کمکت کنم؟"))
    }
    val scope = rememberCoroutineScope()
    val http = remember { OkHttpClient() }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) {
            try {
                val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                if (bytes != null && bytes.size <= MAX_ATTACHMENT_BYTES) {
                    fileData = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
                    fileMime = ctx.contentResolver.getType(uri) ?: "application/octet-stream"
                    fileName = uri.lastPathSegment ?: "attachment"
                    notice = ""
                } else {
                    notice = "حجم فایل باید کمتر از ۸ مگابایت باشد."
                }
            } catch (_: Exception) {
                notice = "خواندن فایل ممکن نشد."
            }
        }
    }

    val speech = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        text = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull() ?: text
    }

    MaterialTheme(
        colorScheme = lightColorScheme(primary = Red, secondary = Blue, background = Color(0xFFF4F8FB))
    ) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Column {
                            Text("ZAHRA AI", color = Red, fontWeight = FontWeight.Bold)
                            Text("دستیار هوشمند", style = MaterialTheme.typography.labelSmall)
                        }
                    },
                    actions = {
                        TextButton(onClick = { settings = !settings }) { Text("تنظیمات") }
                        IconButton(onClick = {
                            chats.clear()
                            chats.add(Msg("assistant", "گفت‌وگوی تازه شروع شد."))
                        }) {
                            Icon(Icons.Default.Delete, "گفت‌وگوی تازه")
                        }
                    }
                )
            },
            bottomBar = {
                Column(Modifier.fillMaxWidth().background(Color.White).padding(8.dp)) {
                    fileName?.let { Text("پیوست: $it", color = Red) }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { picker.launch("*/*") }) {
                            Icon(Icons.Default.AttachFile, "پیوست")
                        }
                        IconButton(onClick = {
                            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "fa-IR")
                            try {
                                speech.launch(intent)
                            } catch (_: Exception) {
                                notice = "تشخیص گفتار در دسترس نیست."
                            }
                        }) {
                            Icon(Icons.Default.Mic, "گفتار")
                        }
                        BasicTextField(
                            value = text,
                            onValueChange = { text = it },
                            modifier = Modifier.weight(1f).background(Color(0xFFF0F4F8), RoundedCornerShape(20.dp)).padding(13.dp),
                            decorationBox = { inner ->
                                if (text.isEmpty()) Text("پیامت را بنویس…", color = Color.Gray)
                                inner()
                            }
                        )
                        IconButton(
                            enabled = !busy && (text.isNotBlank() || fileData != null),
                            onClick = {
                                val question = text.trim().ifBlank { "لطفاً فایل پیوست‌شده را بررسی کن." }
                                chats.add(Msg("user", question))
                                val recentMessages = chats.takeLast(20).toList()
                                text = ""
                                busy = true
                                notice = ""

                                val base = server.trim().trimEnd('/')
                                val attachment = fileData
                                val mime = fileMime
                                val name = fileName
                                fileData = null
                                fileMime = null
                                fileName = null

                                scope.launch {
                                    val answer = withContext(Dispatchers.IO) {
                                        try {
                                            require(base.startsWith("https://")) {
                                                "نشانی HTTPS سرور را در تنظیمات وارد کن."
                                            }

                                            val arr = JSONArray()
                                            recentMessages.forEach { message ->
                                                arr.put(JSONObject().put("role", message.role).put("content", message.text))
                                            }
                                            val payload = JSONObject().put("messages", arr)
                                            if (attachment != null) {
                                                payload.put(
                                                    "attachment",
                                                    JSONObject()
                                                        .put("name", name)
                                                        .put("mimeType", mime)
                                                        .put("dataBase64", attachment)
                                                )
                                            }

                                            val request = Request.Builder()
                                                .url("$base/api/chat")
                                                .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                                                .build()

                                            http.newCall(request).execute().use { response ->
                                                val body = response.body?.string().orEmpty()
                                                check(response.isSuccessful) { "خطای سرور ${response.code}: $body" }
                                                JSONObject(body).optString("reply", "پاسخی دریافت نشد.")
                                            }
                                        } catch (e: Exception) {
                                            "ارتباط برقرار نشد: ${e.message}"
                                        }
                                    }
                                    chats.add(Msg("assistant", answer))
                                    busy = false
                                }
                            }
                        ) {
                            Icon(Icons.Default.Send, "ارسال", tint = Red)
                        }
                    }
                }
            }
        ) { padding ->
            Column(
                Modifier.fillMaxSize().padding(padding).background(Color(0xFFF4F8FB))
            ) {
                if (settings) {
                    Card(Modifier.fillMaxWidth().padding(10.dp)) {
                        Column(Modifier.padding(12.dp)) {
                            Text("اتصال امن به سرور", fontWeight = FontWeight.Bold)
                            OutlinedTextField(
                                value = server,
                                onValueChange = { server = it },
                                label = { Text("نشانی سرور HTTPS") },
                                placeholder = { Text("https://your-server.example.com") },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true
                            )
                            Button(onClick = {
                                prefs.edit().putString("server", server.trim()).apply()
                                settings = false
                            }) { Text("ذخیره") }
                            Text("کلید API فقط باید روی سرور نگهداری شود.", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }

                if (notice.isNotBlank()) {
                    Text(notice, color = Red, modifier = Modifier.padding(12.dp))
                }

                LazyColumn(
                    Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(chats) { message ->
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = if (message.role == "user") Arrangement.End else Arrangement.Start
                        ) {
                            Surface(
                                color = if (message.role == "user") Color(0xFFDDF2FF) else Color.White,
                                shape = RoundedCornerShape(16.dp),
                                shadowElevation = 1.dp,
                                modifier = Modifier.widthIn(max = 320.dp)
                            ) {
                                Column(Modifier.padding(12.dp)) {
                                    Text(message.text)
                                    if (message.role == "assistant") {
                                        TextButton(onClick = { speak(message.text) }) { Text("خواندن پاسخ") }
                                    }
                                }
                            }
                        }
                    }
                    if (busy) {
                        item { Text("در حال پاسخ‌گویی…", color = Red) }
                    }
                }
            }
        }
    }
}
