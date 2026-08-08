
package com.jarvis.app.ui

import android.net.Uri
import android.os.Debug
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.*
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import com.jarvis.app.ai.GenerationChunk
import com.jarvis.app.ai.LocalAIProvider
import com.jarvis.app.voice.VoiceManager
import com.jarvis.app.voice.VoiceState
import kotlinx.coroutines.launch

private val Bg = Color(0xFF070B12)
private val Panel = Color(0xFF101722)
private val Panel2 = Color(0xFF141D2B)
private val Cyan = Color(0xFF00E5FF)
private val Purple = Color(0xFF7C4DFF)

@Composable
fun MainScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val provider = remember { LocalAIProvider(context) }
    var mode by remember { mutableStateOf("BALANCED") }
    var screen by remember { mutableStateOf(0) }
    var status by remember { mutableStateOf("NO MODEL") }
    var prompt by remember { mutableStateOf("") }
    var output by remember { mutableStateOf("") }
    var tps by remember { mutableStateOf(0.0) }
    var generating by remember { mutableStateOf(false) }
    var voiceState by remember { mutableStateOf(VoiceState.IDLE) }
    var voiceError by remember { mutableStateOf("") }

    val voice = remember {
        VoiceManager(
            context,
            { voiceState = it },
            { text -> prompt = text },
            { voiceError = it }
        )
    }
    DisposableEffect(Unit) { onDispose { voice.destroy(); provider.stopGeneration() } }

    val audioPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> if (granted) voice.startListening() else { voiceError = "Microphone permission denied"; voiceState = VoiceState.ERROR } }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) scope.launch {
            status = "LOADING MODEL…"
            val ctx = when (mode) { "BATTERY SAVER" -> 768; "PERFORMANCE" -> 2048; else -> 1536 }
            val threads = when (mode) { "BATTERY SAVER" -> 2; "PERFORMANCE" -> 6; else -> 4 }
            val ok = provider.loadModel(uri, ctx, threads)
            status = if (ok) "LOCAL READY" else "LOAD FAILED"
            screen = if (ok) 0 else 2
        }
    }

    Surface(Modifier.fillMaxSize(), color = Bg) {
        Box(Modifier.fillMaxSize()) {
            AmbientBackground()
            Column(Modifier.fillMaxSize()) {
                TopBar(status, mode)
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    when (screen) {
                        0 -> Home(
                            loaded = provider.isModelLoaded(), status = status,
                            mode = mode, voiceState = voiceState, tps = tps,
                            onChat = { screen = 1 }, onModel = { screen = 2 },
                            onVoice = {
                                if (voiceState == VoiceState.LISTENING) voice.stop()
                                else audioPermission.launch(android.Manifest.permission.RECORD_AUDIO)
                            }
                        )
                        1 -> Chat(
                            output = output, prompt = prompt, tps = tps, generating = generating,
                            onPrompt = { prompt = it },
                            onGenerate = {
                                if (prompt.isBlank() || !provider.isModelLoaded()) return@Chat
                                scope.launch {
                                    generating = true; output = ""
                                    provider.generateStream(prompt).collect { c: GenerationChunk ->
                                        output += c.token; tps = c.tokensPerSec
                                    }
                                    generating = false
                                }
                            },
                            onStop = { provider.stopGeneration(); generating = false },
                            onSpeak = { if (output.isNotBlank()) voice.speak(output) }
                        )
                        2 -> ModelScreen(
                            provider, mode,
                            onMode = { mode = it },
                            onPick = { picker.launch(arrayOf("application/octet-stream", "*/*")) },
                            onUnload = {
                                scope.launch { provider.unloadModel(); status = "NO MODEL" }
                            }
                        )
                        else -> Diagnostics(provider, tps, voice.isRecognitionAvailable())
                    }
                }
                NavigationBar(containerColor = Color(0xCC0A1019)) {
                    NavItem("Home", Icons.Default.Home, screen == 0) { screen = 0 }
                    NavItem("Chat", Icons.Default.Chat, screen == 1) { screen = 1 }
                    NavItem("Model", Icons.Default.Memory, screen == 2) { screen = 2 }
                    NavItem("System", Icons.Default.Tune, screen == 3) { screen = 3 }
                }
            }
        }
    }
}

@Composable private fun TopBar(status: String, mode: String) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(42.dp).clip(CircleShape).background(Cyan.copy(.12f)), Alignment.Center) {
                Icon(Icons.Default.AutoAwesome, null, tint = Cyan)
            }
            Spacer(Modifier.width(10.dp))
            Column {
                Text("JARVIS", fontSize = 20.sp, fontWeight = FontWeight.Black, color = Color.White)
                Text("LOCAL INTELLIGENCE", fontSize = 9.sp, letterSpacing = 2.sp, color = Cyan)
            }
        }
        Column(horizontalAlignment = Alignment.End) {
            StatusPill(status)
            Text(mode, fontSize = 9.sp, color = Color.Gray)
        }
    }
}

@Composable private fun StatusPill(status: String) {
    val ready = status == "LOCAL READY"
    val transition = rememberInfiniteTransition(label = "statusDot")
    val dotAlpha by transition.animateFloat(
        initialValue = 1f, targetValue = 0.35f,
        animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Reverse),
        label = "dotAlpha"
    )
    Surface(shape = RoundedCornerShape(50), color = if (ready) Color(0xFF103B2C) else Color(0xFF202A37)) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background((if (ready) Color(0xFF00E676) else Color(0xFFFFB300)).copy(alpha = if (ready) dotAlpha else 1f))
            )
            Spacer(Modifier.width(6.dp))
            Text(status, fontSize = 10.sp, color = Color.White)
        }
    }
}

@Composable private fun Home(
    loaded: Boolean, status: String, mode: String, voiceState: VoiceState, tps: Double,
    onChat: () -> Unit, onModel: () -> Unit, onVoice: () -> Unit
) {
    Column(
        Modifier.fillMaxSize().padding(horizontal = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(Modifier.height(8.dp))
        JarvisOrb(voiceState, mode, Modifier.size(250.dp))
        Text(
            when (voiceState) { VoiceState.LISTENING -> "LISTENING"; VoiceState.THINKING -> "PROCESSING"; VoiceState.SPEAKING -> "SPEAKING"; VoiceState.ERROR -> "SYSTEM ERROR"; else -> if (loaded) "SYSTEM ONLINE" else "AWAITING MODEL" },
            color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold
        )
        Text(if (loaded) "Local inference ready • %.1f tok/s".format(tps) else "Load a GGUF model to activate JARVIS", color = Color.Gray, fontSize = 12.sp)
        Spacer(Modifier.height(18.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ActionCard("CHAT", Icons.Default.Chat, loaded, onChat, Modifier.weight(1f))
            ActionCard("VOICE", Icons.Default.Mic, true, onVoice, Modifier.weight(1f))
            ActionCard("MODEL", Icons.Default.Memory, true, onModel, Modifier.weight(1f))
        }
        Spacer(Modifier.height(14.dp))
        InfoCard(
            title = "POWER PROFILE",
            value = mode,
            detail = when(mode) {
                "BATTERY SAVER" -> "Low CPU • 768 context • static visuals"
                "PERFORMANCE" -> "High CPU • 2048 context • faster inference"
                else -> "Balanced CPU • 1536 context"
            }
        )
    }
}

@Composable private fun ActionCard(title: String, icon: androidx.compose.ui.graphics.vector.ImageVector, enabled: Boolean, click: () -> Unit, modifier: Modifier) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.95f else 1f, tween(120), label = "cardScale")

    Surface(
        modifier = modifier
            .height(86.dp)
            .scale(scale)
            .clickable(interactionSource = interactionSource, indication = null, enabled = enabled, onClick = click),
        shape = RoundedCornerShape(18.dp),
        color = Panel,
        tonalElevation = 4.dp,
        border = if (pressed && enabled) BorderStroke(1.dp, Cyan.copy(.4f)) else null
    ) {
        Column(Modifier.fillMaxSize().padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Icon(icon, contentDescription = title, tint = if (enabled) Cyan else Color.Gray)
            Spacer(Modifier.height(6.dp))
            Text(title, fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color.White)
        }
    }
}

@Composable private fun JarvisOrb(state: VoiceState, mode: String, modifier: Modifier) {
    if (mode == "BATTERY SAVER" && state == VoiceState.IDLE) {
        Canvas(modifier) { drawCircle(Cyan.copy(.9f), size.minDimension/4f, style=androidx.compose.ui.graphics.drawscope.Stroke(3.dp.toPx())) }
        return
    }
    val transition = rememberInfiniteTransition(label = "orb")
    val pulse by transition.animateFloat(0.92f, 1.08f, infiniteRepeatable(tween(if(state==VoiceState.THINKING) 500 else 1500, easing=LinearEasing), RepeatMode.Reverse), label="pulse")
    val c = when(state) { VoiceState.LISTENING -> Color(0xFFFF1744); VoiceState.THINKING -> Purple; VoiceState.SPEAKING -> Color(0xFF00E676); VoiceState.ERROR -> Color(0xFFFF9800); else -> Cyan }
    Canvas(modifier) {
        val r = size.minDimension*.19f*pulse
        drawCircle(Brush.radialGradient(listOf(c.copy(.38f), Color.Transparent)), r*2.4f)
        drawCircle(c.copy(.14f), r*1.8f)
        drawCircle(c, r, style=androidx.compose.ui.graphics.drawscope.Stroke(4.dp.toPx()))
        drawCircle(c.copy(.7f), r*.32f)
    }
}

@Composable private fun Chat(output:String, prompt:String, tps:Double, generating:Boolean, onPrompt:(String)->Unit, onGenerate:()->Unit, onStop:()->Unit, onSpeak:()->Unit) {
    Column(Modifier.fillMaxSize().padding(14.dp)) {
        Text("COMMAND CONSOLE", color=Cyan, fontSize=11.sp, letterSpacing=2.sp, fontWeight=FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Surface(Modifier.weight(1f).fillMaxWidth(), RoundedCornerShape(20.dp), color=Panel) {
            LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement=Arrangement.spacedBy(10.dp)) {
                if(output.isBlank()) item { EmptyChat() }
                else item {
                    AnimatedVisibility(
                        visible = true,
                        enter = fadeIn(tween(220)) + slideInVertically(tween(220)) { it / 6 }
                    ) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(16.dp),
                            color = Panel2
                        ) {
                            Text(output, Modifier.padding(15.dp), color = Color.White, fontSize = 15.sp, lineHeight = 22.sp)
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
            value=prompt, onValueChange=onPrompt, Modifier.fillMaxWidth(),
            placeholder={Text("Ask JARVIS anything…", color=Color.Gray)},
            maxLines=5, shape=RoundedCornerShape(16.dp),
            colors=OutlinedTextFieldDefaults.colors(
                focusedBorderColor=Cyan, unfocusedBorderColor=Color(0xFF334155),
                focusedTextColor=Color.White, unfocusedTextColor=Color.White
            )
        )
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            Button(onClick=onGenerate, Modifier.weight(1f), enabled=!generating && prompt.isNotBlank(),
                colors=ButtonDefaults.buttonColors(containerColor=Cyan, contentColor=Color.Black), shape=RoundedCornerShape(14.dp)) {
                Icon(if(generating) Icons.Default.HourglassTop else Icons.Default.Send, null); Spacer(Modifier.width(6.dp)); Text(if(generating)"GENERATING" else "GENERATE")
            }
            OutlinedButton(onClick=onStop, enabled=generating, shape=RoundedCornerShape(14.dp)) { Icon(Icons.Default.Stop, null); Text("STOP") }
            IconButton(onClick=onSpeak, enabled=output.isNotBlank()) { Icon(Icons.Default.VolumeUp, contentDescription = "Speak response", tint=Cyan) }
        }
        Text("%.1f tok/s".format(tps), Modifier.padding(start=6.dp), color=Color.Gray, fontSize=10.sp)
    }
}

@Composable private fun EmptyChat() {
    Column(Modifier.fillMaxWidth().padding(top=70.dp), horizontalAlignment=Alignment.CenterHorizontally) {
        Icon(Icons.Default.AutoAwesome, null, tint=Cyan, modifier=Modifier.size(46.dp))
        Spacer(Modifier.height(10.dp))
        Text("JARVIS is ready", color=Color.White, fontWeight=FontWeight.Bold)
        Text("Your conversation stays on this device.", color=Color.Gray, fontSize=12.sp)
    }
}

@Composable private fun ModelScreen(provider: LocalAIProvider, mode:String, onMode:(String)->Unit, onPick:()->Unit, onUnload:()->Unit) {
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Text("MODEL CONTROL", color=Cyan, fontSize=11.sp, letterSpacing=2.sp, fontWeight=FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Card(Modifier.fillMaxWidth(), colors=CardDefaults.cardColors(containerColor=Panel), shape=RoundedCornerShape(20.dp)) {
            Column(Modifier.padding(18.dp)) {
                Text(if(provider.isModelLoaded()) "LOCAL MODEL ONLINE" else "NO MODEL LOADED", color=Color.White, fontWeight=FontWeight.Bold, fontSize=18.sp)
                Text(provider.getLoadedModelUri()?.toString() ?: "Select a .gguf file from device storage", color=Color.Gray, fontSize=11.sp, maxLines=2)
                Spacer(Modifier.height(16.dp))
                Text("POWER PROFILE", color=Color.Gray, fontSize=10.sp)
                Row(Modifier.fillMaxWidth(), horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    listOf("BATTERY SAVER","BALANCED","PERFORMANCE").forEach { m ->
                        FilterChip(selected=mode==m, onClick={onMode(m)}, label={Text(m, fontSize=9.sp)})
                    }
                }
                Spacer(Modifier.height(16.dp))
                Button(onClick=onPick, Modifier.fillMaxWidth(), colors=ButtonDefaults.buttonColors(containerColor=Cyan, contentColor=Color.Black), shape=RoundedCornerShape(14.dp)) {
                    Icon(Icons.Default.FolderOpen,null); Spacer(Modifier.width(8.dp)); Text("SELECT GGUF MODEL")
                }
                if(provider.isModelLoaded()) {
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick=onUnload, Modifier.fillMaxWidth(), shape=RoundedCornerShape(14.dp)) { Icon(Icons.Default.Delete,null); Spacer(Modifier.width(6.dp)); Text("UNLOAD MODEL") }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        InfoCard("OPTIMIZATION", "ARM64 • MMAP • ${when(mode){"BATTERY SAVER"->"2";"PERFORMANCE"->"6";else->"4"}} THREADS", "Model is copied to private storage before native loading.")
    }
}

@Composable private fun Diagnostics(provider: LocalAIProvider, tps:Double, stt:Boolean) {
    val mi = remember { Debug.MemoryInfo() }
    LaunchedEffect(Unit) { Debug.getMemoryInfo(mi) }
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Text("SYSTEM DIAGNOSTICS", color=Cyan, fontSize=11.sp, letterSpacing=2.sp, fontWeight=FontWeight.Bold)
        Spacer(Modifier.height(10.dp))
        InfoCard("NATIVE ENGINE", if(provider.isModelLoaded()) "ONLINE" else "OFFLINE", "llama.cpp • ARM64")
        InfoCard("PROCESS MEMORY", "${mi.totalPss/1024} MB", "Current process PSS")
        InfoCard("INFERENCE", "%.2f tok/s".format(tps), "Measured during generation")
        InfoCard("VOICE", if(stt) "AVAILABLE" else "UNAVAILABLE", "Tap-to-talk • no background listening")
        InfoCard("PRIVACY", "LOCAL", "Selected GGUF is copied to app-private storage")
    }
}

@Composable private fun InfoCard(title:String, value:String, detail:String) {
    Card(Modifier.fillMaxWidth().padding(vertical=4.dp), colors=CardDefaults.cardColors(containerColor=Panel), shape=RoundedCornerShape(16.dp)) {
        Row(Modifier.padding(14.dp), verticalAlignment=Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(Cyan))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, color=Color.Gray, fontSize=9.sp, letterSpacing=1.sp)
                Text(value, color=Color.White, fontWeight=FontWeight.Bold, fontSize=14.sp)
                Text(detail, color=Color.Gray, fontSize=10.sp)
            }
        }
    }
}

@Composable private fun RowScope.NavItem(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, selected: Boolean, click: () -> Unit) {
    NavigationBarItem(
        selected = selected,
        onClick = click,
        icon = { Icon(icon, contentDescription = label) },
        label = { Text(label, fontSize = 9.sp) },
        colors = NavigationBarItemDefaults.colors(selectedIconColor = Cyan, selectedTextColor = Cyan, indicatorColor = Cyan.copy(.10f))
    )
}

@Composable private fun AmbientBackground() {
    Canvas(Modifier.fillMaxSize()) {
        drawCircle(Color(0xFF00E5FF).copy(.035f), 380f, Offset(size.width*.12f, size.height*.08f))
        drawCircle(Color(0xFF7C4DFF).copy(.03f), 420f, Offset(size.width*.9f, size.height*.75f))
    }
}
