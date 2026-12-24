package app.hushly

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.delay
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.*

val Accent = Color(0xFFF0441E)
private val Bg = Color(0xFFD5D8D7)
private val Plate = Color(0xFFE7E7E7)
private val Tray = Color(0xFFCACDCC)
private val Grey = Color(0xFFA3A8A7)
private val Faint = Color(0xFFB9BDBC)
private val Ink = Color.Black
private val Warm = Color(0xFF2B2523)

/** Unidade da referência: a tela do mockup tem 394 px de largura. */
private val LocalU = staticCompositionLocalOf { 1.dp }
private val Number.u: Dp @Composable get() = LocalU.current * this.toFloat()
private val Number.us: TextUnit
    @Composable get() {
        val d = LocalU.current * this.toFloat()
        return with(LocalDensity.current) { d.toSp() }
    }

@Composable
private fun T(
    text: String, size: Number, color: Color = Ink, weight: FontWeight = FontWeight.Normal,
    modifier: Modifier = Modifier, tracking: Double = -0.02,
) {
    BasicText(
        text, modifier,
        TextStyle(color = color, fontSize = size.us, fontWeight = weight, letterSpacing = tracking.em),
        maxLines = 1, overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun Modifier.tap(label: String, onClick: () -> Unit) = this
    .semantics { contentDescription = label }
    .clickable(remember { MutableInteractionSource() }, null, role = Role.Button, onClick = onClick)

@Composable
private fun Screen(content: @Composable ColumnScope.() -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize().background(Bg).systemBarsPadding()) {
        // em telas curtas, encolhe tudo por igual
        CompositionLocalProvider(LocalU provides minOf(maxWidth / 394, maxHeight / 800)) {
            Column(Modifier.fillMaxSize(), content = content)
        }
    }
}

@Composable
private fun now(): LocalDateTime {
    var t by remember { mutableStateOf(LocalDateTime.now()) }
    LaunchedEffect(Engine.visible) {
        while (Engine.visible) { // com o app fechado o relógio para
            t = LocalDateTime.now()
            delay(1000L - t.nano / 1_000_000)
        }
    }
    return t
}

// ---------------------------------------------------------------- carregamento

@Composable
fun LoadingScreen(onDone: () -> Unit) {
    val ctx = LocalContext.current
    var shown by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        val start = withFrameMillis { it }
        while (shown < 1f) withFrameMillis {
            shown = minOf((it - start) / 2600f, if (Engine.loaded) 1f else 0.9f).coerceAtLeast(shown)
        }
        delay(350)
        onDone()
    }
    val charge = remember {
        ctx.getSystemService(android.os.BatteryManager::class.java)
            .getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)
    }
    val volume = remember { Engine.volumePercent() }
    val date = now().format(DateTimeFormatter.ofPattern("EEEE, d 'de' MMMM, HH:mm", Locale.forLanguageTag("pt-BR")))
        .replaceFirstChar { it.uppercase() }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        Canvas(Modifier.fillMaxSize()) {
            drawRect(
                Brush.verticalGradient(
                    0f to Color(0xFFEDEAE8), 0.42f to Color(0xFFF1E9E1), 0.56f to Color(0xFFF8DDB6),
                    0.67f to Color(0xFFF9AE5C), 0.78f to Color(0xFFF56F2B), 0.9f to Accent, 1f to Color(0xFFC9310F),
                )
            )
            // o brilho sobe mais à direita, como na referência
            drawRect(
                Brush.radialGradient(
                    listOf(Color(0x88F78A34), Color(0x00F78A34)),
                    Offset(size.width * 1.05f, size.height * 0.74f), size.width * 0.75f,
                )
            )
            drawRect(
                Brush.radialGradient(
                    listOf(Color(0x77FFE9C9), Color(0x00FFE9C9)),
                    Offset(0f, size.height * 0.6f), size.width * 0.6f,
                )
            )
        }
        CompositionLocalProvider(LocalU provides minOf(maxWidth / 394, maxHeight / 840)) {
            Column(Modifier.fillMaxSize().systemBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
                Spacer(Modifier.height(46.u))
                T("Hushly", 33, Warm, tracking = -0.04)
                Spacer(Modifier.height(5.u))
                T(date, 16, Warm)
                Spacer(Modifier.weight(0.8f))
                T("Preparando a escuta", 14, Warm)
                T("${(shown * 100).toInt()}%", 88, Warm, FontWeight.Light, tracking = -0.06)
                Row(horizontalArrangement = Arrangement.spacedBy(20.u)) {
                    T("Voz offline", 14, Warm)
                    T("Português", 14, Warm)
                }
                Spacer(Modifier.height(30.u))
                Row(Modifier.width(306.u).clip(RoundedCornerShape(22.u)).background(Color(0x66FFFFFF)).padding(vertical = 15.u)) {
                    Stat("$charge%", "Bateria") { batteryIcon(Warm) }
                    Stat("$volume%", "Volume") { speakerIcon(Warm) }
                    Stat("${Engine.words.count { it.on }}", "Palavras ativas") { waveIcon(Warm) }
                }
                Spacer(Modifier.height(24.u))
                Row(Modifier.clip(CircleShape).background(Color(0x99FFF6EA)).padding(horizontal = 18.u, vertical = 10.u)) {
                    T(if (Engine.loaded) Engine.modelError ?: "Tudo pronto" else "Carregando voz", 15, Warm)
                }
                Spacer(Modifier.weight(1f))
                Canvas(Modifier.size(86.u)) {
                    val inset = 2.dp.toPx()
                    drawCircle(Brush.verticalGradient(listOf(Color(0xFFFF8A4C), Color(0xFFF0512A))))
                    drawArc(
                        Color.White, -90f, 360f * shown, false, Offset(inset, inset),
                        Size(size.width - 2 * inset, size.height - 2 * inset),
                        style = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round),
                    )
                    personWave(Color.White)
                }
                Spacer(Modifier.height(16.u))
                T("Ouvindo por você", 17, Color.White)
                Spacer(Modifier.height(34.u))
            }
        }
    }
}

@Composable
private fun RowScope.Stat(value: String, label: String, icon: DrawScope.() -> Unit) {
    Column(
        Modifier.weight(1f).semantics(mergeDescendants = true) { contentDescription = label },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Canvas(Modifier.size(26.u)) { icon() }
        Spacer(Modifier.height(8.u))
        T(value, 15, Warm)
    }
}

// ---------------------------------------------------------------- início

@Composable
fun HomeScreen(onToggle: () -> Unit, onOff: () -> Unit, onWords: () -> Unit, onAmbient: () -> Unit) {
    val time = now()
    // primeira abertura: pergunta a palavra-chave
    var adding by remember { mutableStateOf(Engine.words.isEmpty()) }
    val called = Engine.calledBy
    val active = Engine.words.filter { it.on }.joinToString(", ") { it.text.replaceFirstChar(Char::uppercase) }
    Screen {
        Column(Modifier.padding(start = 17.u, top = 14.u, end = 17.u)) {
            T(
                if (called != null) "Te chamaram" else if (Engine.listening) "Ouvindo" else if (Engine.armed) "Esperando música" else "Hushly", 35,
                if (called != null) Accent else Ink, FontWeight.Bold, tracking = -0.03,
            )
            T(
                Engine.message ?: when {
                    called != null -> "“$called”"
                    active.isEmpty() -> "Escolher palavra"
                    else -> if (',' in active) "Palavras: $active" else "Palavra: $active"
                }, 35, Grey, FontWeight.Bold, tracking = -0.03,
                modifier = Modifier.offset(y = (-7).u).tap("Escolher palavra-chave") { if (Engine.words.isEmpty()) adding = true else onWords() },
            )
        }
        DotClock(time, called != null, Modifier.fillMaxWidth().weight(1f))
        Spacer(Modifier.height(8.u))
        Row(Modifier.fillMaxWidth().padding(horizontal = 5.u), Arrangement.SpaceBetween) {
            Canvas(Modifier.size(191.u).tap("Abrir palavras e ajustes", onWords)) {
                dial()
                clockHands(time)
            }
            Column(
                Modifier.size(191.u).clip(RoundedCornerShape(48.u)).background(Tray).padding(13.u),
                Arrangement.SpaceBetween,
            ) {
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                    Orb(Color(0xFFADA18F), "Testar chamado", null, { Engine.trigger("teste") }) { ring() }
                    Orb(Color(0xFFAFA7FB), "Pausar em vez de abaixar", Engine.pauseMode, Engine::togglePause) {
                        if (Engine.pauseMode) pauseIcon() else duckIcon()
                    }
                }
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                    Orb(Color(0xFF7B9C8C), "Vibrar ao ser chamado", Engine.vibrate, Engine::toggleVibrate) { vibrateIcon() }
                    Orb(Color(0xFFFF9FEF), "Ouvir ao redor pelo microfone do celular", Engine.relay, Engine::toggleRelay) { spark() }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.u, vertical = 12.u), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            RoundButton("Adicionar palavra", { adding = true }) { keyboardIcon() }
            Halftone(Engine.listening, if (Engine.listening) "Parar de ouvir" else "Começar a ouvir", onToggle, onOff)
            RoundButton("Ver o que ele ouve", onAmbient) { squareRing() }
        }
    }
    if (adding) WordDialog(null) { adding = false }
}

/** [on] nulo = botão de ação, sem estado ligado/desligado. */
@Composable
private fun Orb(color: Color, label: String, on: Boolean?, onClick: () -> Unit, icon: DrawScope.() -> Unit) {
    val state = when (on) { null -> ""; true -> ", ligado"; false -> ", desligado" }
    Canvas(Modifier.size(75.u).tap(label + state, onClick)) {
        drawCircle(color)
        icon()
        if (on == true) drawCircle(Accent, size.width * 0.045f, Offset(size.width / 2, size.height * 0.88f))
    }
}

@Composable
private fun RoundButton(label: String, onClick: () -> Unit, icon: DrawScope.() -> Unit) {
    Canvas(Modifier.size(58.u).tap(label, onClick)) {
        drawCircle(
            Grey, size.width / 2 - 1f,
            style = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(1.dp.toPx(), 2.dp.toPx()))),
        )
        icon()
    }
}

/** Laranja = microfone aberto; branco = fechado. Segurar desliga também a prontidão. */
@Composable
private fun Halftone(on: Boolean, label: String, onClick: () -> Unit, onHold: () -> Unit) {
    Canvas(
        Modifier.size(124.u, 58.u).semantics { contentDescription = label }.combinedClickable(
            remember { MutableInteractionSource() }, null, role = Role.Button,
            onLongClickLabel = "Desligar de vez", onLongClick = onHold, onClick = onClick,
        )
    ) {
        val b = size.height * 0.055f
        drawRoundRect(Faint, cornerRadius = CornerRadius(size.height / 2))
        drawRoundRect(
            if (on) Accent else Plate, Offset(b, b), Size(size.width - 2 * b, size.height - 2 * b), CornerRadius(size.height / 2),
        )
        val p = size.width / 38
        val boost = if (on) 0.75f + Engine.level * 1.6f else 1f
        for (ix in -9..9) for (iy in -5..5) {
            val d = (ix / 9.5f).pow(2) + (iy / 5.6f).pow(2)
            val r = p * 0.5f * (1.1f - d) * boost
            if (r > 0.3f) drawCircle(if (on) Color.White else Ink, minOf(r, p * 0.48f), Offset(center.x + ix * p, center.y + iy * p))
        }
    }
}

private val Glyphs = listOf(
    ".###.|#...#|#...#|#...#|#...#|#...#|.###.", "..#..|.##..|..#..|..#..|..#..|..#..|.###.",
    ".###.|#...#|....#|...#.|..#..|.#...|#####", ".###.|#...#|....#|..##.|....#|#...#|.###.",
    "...#.|..##.|.#.#.|#..#.|#####|...#.|...#.", "#####|#....|####.|....#|....#|#...#|.###.",
    "..###|.#...|#....|####.|#...#|#...#|.###.", "#####|....#|...#.|..#..|..#..|.#...|.#...",
    ".###.|#...#|#...#|.###.|#...#|#...#|.###.", ".###.|#...#|#...#|.####|....#|...#.|###..",
).map { it.split("|") }

@Composable
private fun DotClock(t: LocalDateTime, alert: Boolean, modifier: Modifier) {
    Canvas(modifier.semantics { contentDescription = "%02d:%02d".format(t.hour, t.minute) }) {
        val p = minOf(size.width / 394f * 12.7f, size.height / 25f)
        val g = p / 1.5f
        val nx = (size.width / g).toInt()
        val ny = (size.height / g).toInt()
        val ox = (size.width - (nx - 1) * g) / 2
        val oy = (size.height - (ny - 1) * g) / 2
        val pts = ArrayList<Offset>(nx * ny)
        for (y in 0 until ny) for (x in 0 until nx) pts += Offset(ox + x * g, oy + y * g)
        drawPoints(pts, PointMode.Points, Color(0xFF8F9493), g * 0.24f, StrokeCap.Round)
        val x0 = center.x - 5 * p
        val y0 = center.y - 11 * p
        listOf(t.hour, t.minute, t.second).forEachIndexed { row, v ->
            val c = if (row == 2) Grey else if (alert) Accent else Ink
            listOf(v / 10, v % 10).forEachIndexed { col, digit ->
                Glyphs[digit].forEachIndexed { gy, line ->
                    line.forEachIndexed { gx, ch ->
                        if (ch == '#') drawCircle(c, p * 0.4f, Offset(x0 + (col * 6 + gx) * p, y0 + (row * 8 + gy) * p))
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- palavras e ajustes

@Composable
fun WordsScreen(onBack: () -> Unit) {
    var editing by remember { mutableStateOf<String?>(null) }
    var adding by remember { mutableStateOf(false) }
    Screen {
        Row(Modifier.fillMaxWidth().padding(start = 17.u, top = 14.u, end = 8.u), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            T("Palavras", 35, Ink, FontWeight.Bold, tracking = -0.03)
            Canvas(Modifier.size(48.u).tap("Voltar", onBack)) {
                val w = size.width * 0.16f
                val path = Path().apply {
                    moveTo(center.x - w, center.y - w / 2)
                    lineTo(center.x, center.y + w / 2)
                    lineTo(center.x + w, center.y - w / 2)
                }
                drawPath(path, Ink, style = Stroke(size.width * 0.04f))
            }
        }
        T(
            Engine.message ?: if (Engine.pauseMode) "Modo pausar ligado" else "Ao te chamarem, música em ${Engine.duckPercent}%",
            17, Color(0xFF6A6F6E), modifier = Modifier.padding(start = 17.u),
        )
        Box(Modifier.fillMaxWidth().weight(1f), Alignment.Center) {
            Canvas(
                Modifier.padding(vertical = 6.u).sizeIn(maxWidth = 358.u, maxHeight = 358.u).aspectRatio(1f)
                    .semantics { contentDescription = "Volume durante o chamado: ${Engine.duckPercent}%" }
                    .pointerInput(Unit) {
                        detectDragGestures { change, _ ->
                            change.consume()
                            val x = change.position.x - size.width / 2f
                            val y = change.position.y - size.height / 2f
                            val deg = (Math.toDegrees(atan2(x, -y).toDouble()).toFloat() + 360f) % 360f
                            val v = (deg / 3.6f).roundToInt()
                            // impede o salto de 0 para 100 ao cruzar o topo
                            if (abs(v - Engine.duckPercent) < 50) Engine.changeDuck(v)
                        }
                    }
            ) {
                dial()
                val a = Engine.duckPercent * 3.6f
                mark(a, 0.80f, 0.91f, Ink, 0.036f)
                mark(a, 0.88f, 0.91f, Accent, 0.026f)
                for (i in 0..minOf(35, (a / 10f).toInt())) drawCircle(Accent, size.width * 0.0075f, polar(i * 10f, 0.955f))
            }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.u), Arrangement.spacedBy(6.u)) {
            Engine.words.forEach { w ->
                Column(
                    Modifier.size(172.u, 226.u).clip(RoundedCornerShape(22.u)).background(Plate)
                        .tap("Editar ${w.text}") { editing = w.text }.padding(11.u)
                ) {
                    Box(
                        Modifier.size(49.u).clip(CircleShape).background(if (w.on) Ink else Grey)
                            .tap(if (w.on) "Desativar ${w.text}" else "Ativar ${w.text}") { Engine.toggleWord(w.text) },
                        Alignment.Center,
                    ) {
                        T(if (w.on) "ON" else "OFF", 13, Color.White, FontWeight.Bold, tracking = 0.0)
                    }
                    Spacer(Modifier.weight(1f))
                    T("Palavra-chave", 16, Grey)
                    T(
                        w.text.replaceFirstChar { it.uppercase() },
                        if (w.text.length <= 7) 42 else if (w.text.length <= 11) 27 else 20,
                        if (w.on) Ink else Grey, tracking = -0.05,
                    )
                }
            }
            val corner = 22.u
            Column(
                Modifier.size(172.u, 226.u).clip(RoundedCornerShape(corner)).tap("Adicionar palavra") { adding = true }
                    .drawBehind {
                        drawRoundRect(Grey, cornerRadius = CornerRadius(corner.toPx()), style = Stroke(1.5.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx()))))
                    }.padding(11.u)
            ) {
                Box(Modifier.size(49.u).clip(CircleShape).background(Accent), Alignment.Center) {
                    T("+", 26, Color.White, FontWeight.Bold, tracking = 0.0)
                }
                Spacer(Modifier.weight(1f))
                T("Mais um nome?", 16, Grey)
                T("Adicionar", 34, Ink, tracking = -0.05)
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.u, vertical = 26.u), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            RoundButton("Testar chamado", { Engine.trigger("teste"); Engine.say("Testando") }) { playIcon() }
            HoldRuler()
            RoundButton("Adicionar palavra", { adding = true }) {
                val r = size.width * 0.1f
                val s = size.width * 0.03f
                drawLine(Ink, center - Offset(r, 0f), center + Offset(r, 0f), s)
                drawLine(Ink, center - Offset(0f, r), center + Offset(0f, r), s)
            }
        }
    }
    if (adding) WordDialog(null) { adding = false }
    editing?.let { WordDialog(it) { editing = null } }
}

/** Régua preta: segundos de silêncio até a música voltar. */
@Composable
private fun HoldRuler() {
    val measurer = rememberTextMeasurer()
    val style = TextStyle(color = Color.White, fontSize = 17.us, letterSpacing = (-0.03).em)
    Canvas(
        Modifier.size(232.u, 57.u).clip(CircleShape).background(Ink)
            .semantics { contentDescription = "A música volta após ${Engine.holdSeconds} segundos" }
            .pointerInput(Unit) {
                var pos = 0f
                detectHorizontalDragGestures(onDragStart = { pos = Engine.holdSeconds.toFloat() }) { c, dx ->
                    c.consume()
                    pos = (pos - dx / (size.width / 34f)).coerceIn(3f, 60f)
                    if (pos.roundToInt() != Engine.holdSeconds) Engine.changeHold(pos.roundToInt())
                }
            }
    ) {
        val step = size.width / 34f
        val cur = Engine.holdSeconds
        for (s in 0..78) {
            val x = center.x + (s - cur) * step
            if (x < 0 || x > size.width) continue
            val h = size.height * if (s % 5 == 0) 0.24f else 0.13f
            val c = if (s % 5 == 0) Color.White else Color(0xFF9A9A9A)
            drawLine(c, Offset(x, 0f), Offset(x, h), 1.dp.toPx())
            drawLine(c, Offset(x, size.height - h), Offset(x, size.height), 1.dp.toPx())
        }
        drawLine(Accent, Offset(center.x, 0f), Offset(center.x, size.height), 2.dp.toPx())
        val t = measurer.measure("$cur s", style)
        drawText(t, topLeft = Offset(center.x + step, center.y - t.size.height / 2f))
        val v = measurer.measure("volta em", style.copy(color = Color(0xFF8A8A8A)))
        drawText(v, topLeft = Offset(center.x - step - v.size.width, center.y - v.size.height / 2f))
    }
}

@Composable
private fun WordDialog(old: String?, onClose: () -> Unit) {
    var text by remember { mutableStateOf(old ?: "") }
    var error by remember { mutableStateOf<String?>(null) }
    val focus = remember { FocusRequester() }
    val save = {
        error = Engine.putWord(old, text)
        if (error == null) onClose()
    }
    val unit = minOf(LocalConfiguration.current.screenWidthDp / 394f, 1.3f).dp
    Dialog(onClose) {
        CompositionLocalProvider(LocalU provides unit) {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Plate).padding(22.dp)) {
                T(error ?: if (old == null) "Nome ou apelido que te chama" else "Editar palavra-chave", 17, if (error != null) Color(0xFFB92C0C) else Color(0xFF6A6F6E))
                BasicTextField(
                    text, { text = it.take(24); error = null },
                    Modifier.fillMaxWidth().padding(vertical = 14.dp).focusRequester(focus)
                        .semantics { contentDescription = "Palavra-chave" },
                    textStyle = TextStyle(color = Ink, fontSize = 34.us, letterSpacing = (-0.04).em),
                    singleLine = true, cursorBrush = SolidColor(Accent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions { save() },
                )
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                    Pill(if (old == null) "Cancelar" else "Excluir", Faint) {
                        if (old != null) Engine.removeWord(old)
                        onClose()
                    }
                    Pill("Salvar", Accent) { save() }
                }
            }
        }
        LaunchedEffect(Unit) { focus.requestFocus() }
    }
}

@Composable
private fun Pill(label: String, bg: Color, onClick: () -> Unit) {
    Box(Modifier.height(48.dp).clip(CircleShape).background(bg).tap(label, onClick).padding(horizontal = 24.dp), Alignment.Center) {
        T(label, 16, Ink, FontWeight.Bold)
    }
}

// ---------------------------------------------------------------- ao redor

/** Mostra o que o microfone ouve. As frases aparecem e evaporam: nada é salvo. */
@Composable
fun AmbientScreen(onToggle: () -> Unit, onOff: () -> Unit, onBack: () -> Unit) {
    DisposableEffect(Unit) {
        Engine.watching = true
        onDispose {
            Engine.watching = false
            Engine.heard.clear()
        }
    }
    Screen {
        Row(Modifier.fillMaxWidth().padding(start = 17.u, top = 14.u, end = 8.u), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            T("Ao redor", 35, Ink, FontWeight.Bold, tracking = -0.03)
            Canvas(Modifier.size(48.u).tap("Voltar", onBack)) {
                val w = size.width * 0.16f
                val path = Path().apply {
                    moveTo(center.x - w, center.y - w / 2)
                    lineTo(center.x, center.y + w / 2)
                    lineTo(center.x + w, center.y - w / 2)
                }
                drawPath(path, Ink, style = Stroke(size.width * 0.04f))
            }
        }
        T(
            Engine.message ?: if (Engine.listening) "Nada fica salvo" else "Toque para ouvir", 35, Grey, FontWeight.Bold,
            tracking = -0.03, modifier = Modifier.padding(start = 17.u).offset(y = (-7).u),
        )
        Box(Modifier.fillMaxWidth().weight(1f)) {
            DotField(Modifier.matchParentSize())
            Column(Modifier.fillMaxSize().padding(vertical = 12.u), verticalArrangement = Arrangement.Bottom) {
                Engine.heard.forEach { h ->
                    key(h.id) { HeardLine(h) { Engine.heard.remove(h) } }
                }
                val partial = Engine.partial
                if (partial.isNotBlank()) T(partial, 24, Grey, modifier = Modifier.padding(horizontal = 17.u, vertical = 4.u))
                else if (Engine.heard.isEmpty()) T(if (Engine.listening) "Silêncio…" else "", 24, Faint, modifier = Modifier.padding(horizontal = 17.u))
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.u, vertical = 12.u), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Spacer(Modifier.size(58.u))
            Halftone(Engine.listening, if (Engine.listening) "Parar de ouvir" else "Começar a ouvir", onToggle, onOff)
            Spacer(Modifier.size(58.u))
        }
    }
}

private fun Modifier.softBlur(r: Float) = if (r < 0.3f) this else blur(r.dp, BlurredEdgeTreatment.Unbounded)

/** Uma frase: as palavras surgem uma a uma e, segundos depois, evaporam em ordem aleatória. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HeardLine(h: Heard, onGone: () -> Unit) {
    val words = remember(h.id) { h.text.split(" ").filter { it.isNotBlank() } }
    val appear = remember { Animatable(0f) }
    val vanish = remember { Animatable(0f) }
    val total = 300f + 70f * words.size
    LaunchedEffect(h.id) {
        appear.animateTo(1f, tween(total.toInt(), easing = LinearEasing))
        delay(if (h.kind == Heard.SPEECH) 4500 else 7000)
        vanish.animateTo(1f, tween(1700, easing = LinearEasing))
        onGone()
    }
    val color = when (h.kind) { Heard.CALLED -> Accent; Heard.DOUBT -> Color(0xFF7D8281); else -> Ink }
    val weight = if (h.kind == Heard.SPEECH) FontWeight.Normal else FontWeight.Bold
    FlowRow(Modifier.fillMaxWidth().padding(horizontal = 17.u, vertical = 3.u)) {
        words.forEachIndexed { i, w ->
            val a = ((appear.value * total - i * 70f) / 300f).coerceIn(0f, 1f)
            val seed = remember(h.id, i) { ((w.hashCode() * 31 + i * 17) and 0xFF) / 255f }
            val v = (vanish.value * 1.6f - seed * 0.6f).coerceIn(0f, 1f)
            val rise = 40.u
            T(
                "$w ", 30, color, weight, tracking = -0.03 + v * 0.12,
                modifier = Modifier
                    .graphicsLayer {
                        alpha = a * (1f - v) * (1f - v)
                        translationY = (1f - a) * 12f * density - v * rise.toPx()
                        scaleX = 1f + v * 0.12f
                        scaleY = 1f + v * 0.12f
                    }
                    .softBlur((1f - a) * 6f + v * 12f),
            )
        }
    }
}

/** Fundo de pontos, como o do relógio. */
@Composable
private fun DotField(modifier: Modifier) {
    Canvas(modifier) {
        val g = size.width / 394f * 8.47f
        val nx = (size.width / g).toInt()
        val ny = (size.height / g).toInt()
        val ox = (size.width - (nx - 1) * g) / 2
        val oy = (size.height - (ny - 1) * g) / 2
        val pts = ArrayList<Offset>(nx * ny)
        for (y in 0 until ny) for (x in 0 until nx) pts += Offset(ox + x * g, oy + y * g)
        drawPoints(pts, PointMode.Points, Color(0xFFB4B8B7), g * 0.24f, StrokeCap.Round)
    }
}

// ---------------------------------------------------------------- desenho

private fun DrawScope.polar(deg: Float, r: Float): Offset {
    val a = Math.toRadians(deg.toDouble())
    val k = size.width / 2 * r
    return Offset(center.x + (sin(a) * k).toFloat(), center.y - (cos(a) * k).toFloat())
}

private fun DrawScope.mark(deg: Float, from: Float, to: Float, c: Color, w: Float = 0.022f) =
    drawLine(c, polar(deg, from), polar(deg, to), size.width / 2 * w, StrokeCap.Round)

private fun DrawScope.dial() {
    drawCircle(Plate)
    for (i in 0 until 36) drawCircle(Faint, size.width * 0.006f, polar(i * 10f, 0.955f))
    mark(0f, 0.82f, 0.87f, Faint, 0.028f)
    mark(90f, 0.81f, 0.87f, Ink)
    mark(270f, 0.81f, 0.87f, Ink)
    drawCircle(Color(0xFFD9DBDA), size.width * 0.166f)
    drawCircle(Ink, size.width * 0.147f)
    for (a in listOf(0f, 120f, 240f)) mark(a, 0.225f, 0.265f, Color.White, 0.022f)
    val tri = Path().apply {
        for (i in 0..2) {
            val tip = polar(i * 120f, 0.115f)
            val mid = polar(i * 120f + 60f, 0.028f)
            val next = polar((i + 1) * 120f, 0.115f)
            if (i == 0) moveTo(tip.x, tip.y)
            quadraticTo(mid.x, mid.y, next.x, next.y)
        }
        close()
    }
    drawPath(tri, Plate)
    drawPath(tri, Plate, style = Stroke(size.width * 0.026f, join = StrokeJoin.Round))
}

private fun DrawScope.clockHands(t: LocalDateTime) {
    val h = (t.hour % 12 + t.minute / 60f) * 30f
    val m = t.minute * 6f
    mark(h, 0.78f, 0.86f, Ink, 0.034f)
    mark(m, 0.82f, 0.87f, Ink, 0.022f)
    for (a in listOf(h, m, t.second * 6f)) drawCircle(Accent, size.width * 0.009f, polar(a, 0.955f))
}

private fun DrawScope.ring() = drawCircle(Ink, size.width * 0.2f, style = Stroke(size.width * 0.095f))

private fun DrawScope.bars(hs: List<Float>, c: Color = Ink, gap: Float = 0.1f, w: Float = 0.05f) {
    hs.forEachIndexed { i, h ->
        val x = center.x + (i - (hs.size - 1) / 2f) * size.width * gap
        drawLine(c, Offset(x, center.y - size.height * h), Offset(x, center.y + size.height * h), size.width * w, StrokeCap.Round)
    }
}

private fun DrawScope.duckIcon() = bars(listOf(0.2f, 0.15f, 0.1f, 0.05f, 0.02f))
private fun DrawScope.pauseIcon() = bars(listOf(0.15f, 0.15f), gap = 0.18f, w = 0.085f)
private fun DrawScope.waveIcon(c: Color) = bars(listOf(0.12f, 0.3f, 0.42f, 0.22f, 0.1f), c, 0.18f, 0.07f)

private fun DrawScope.vibrateIcon() {
    val s = size.width
    val st = Stroke(s * 0.035f, cap = StrokeCap.Round)
    drawRoundRect(Ink, Offset(center.x - s * 0.09f, center.y - s * 0.17f), Size(s * 0.18f, s * 0.34f), CornerRadius(s * 0.04f), st)
    for (k in listOf(-1f, 1f)) {
        drawLine(Ink, center + Offset(k * s * 0.17f, -s * 0.11f), center + Offset(k * s * 0.17f, s * 0.11f), st.width, StrokeCap.Round)
        drawLine(Ink, center + Offset(k * s * 0.24f, -s * 0.05f), center + Offset(k * s * 0.24f, s * 0.05f), st.width, StrokeCap.Round)
    }
}

private fun DrawScope.spark() {
    val r = size.width * 0.21f
    val p = Path().apply {
        moveTo(center.x, center.y - r)
        for (i in 1..4) {
            val a = Math.toRadians(i * 90.0)
            quadraticTo(center.x, center.y, center.x + (sin(a) * r).toFloat(), center.y - (cos(a) * r).toFloat())
        }
    }
    drawPath(p, Ink)
    drawPath(p, Ink, style = Stroke(size.width * 0.02f, join = StrokeJoin.Round))
}

private fun DrawScope.keyboardIcon() {
    val w = size.width * 0.42f
    val h = w * 0.66f
    val o = center - Offset(w / 2, h / 2)
    drawRoundRect(Ink, o, Size(w, h), CornerRadius(w * 0.13f))
    val d = w * 0.09f
    for (y in 0..1) for (x in 0..4) drawRect(Bg, o + Offset(w * (0.12f + x * 0.167f), h * (0.2f + y * 0.24f)), Size(d, d))
    drawRect(Bg, o + Offset(w * 0.28f, h * 0.7f), Size(w * 0.44f, d))
}

private fun DrawScope.squareRing() {
    val w = size.width * 0.38f
    drawRoundRect(Ink, center - Offset(w / 2, w / 2), Size(w, w), CornerRadius(w * 0.24f))
    drawCircle(Bg, w * 0.22f, style = Stroke(w * 0.11f))
}

private fun DrawScope.playIcon() {
    val r = size.width * 0.12f
    val p = Path().apply {
        moveTo(center.x - r * 0.7f, center.y - r)
        lineTo(center.x + r, center.y)
        lineTo(center.x - r * 0.7f, center.y + r)
        close()
    }
    drawPath(p, Ink)
}

private fun DrawScope.batteryIcon(c: Color) {
    val s = size.width
    drawRoundRect(c, Offset(s * 0.08f, s * 0.28f), Size(s * 0.74f, s * 0.44f), CornerRadius(s * 0.1f), Stroke(s * 0.06f))
    drawRect(c, Offset(s * 0.18f, s * 0.38f), Size(s * 0.4f, s * 0.24f))
    drawLine(c, Offset(s * 0.92f, s * 0.42f), Offset(s * 0.92f, s * 0.58f), s * 0.07f)
}

private fun DrawScope.speakerIcon(c: Color) {
    val s = size.width
    val p = Path().apply {
        moveTo(s * 0.1f, s * 0.38f)
        lineTo(s * 0.28f, s * 0.38f)
        lineTo(s * 0.5f, s * 0.2f)
        lineTo(s * 0.5f, s * 0.8f)
        lineTo(s * 0.28f, s * 0.62f)
        lineTo(s * 0.1f, s * 0.62f)
        close()
    }
    drawPath(p, c, style = Stroke(s * 0.06f, join = StrokeJoin.Round))
    for (r in listOf(0.16f, 0.32f)) drawArc(
        c, -45f, 90f, false, Offset(s * (0.52f - r), s * (0.5f - r)), Size(s * 2 * r, s * 2 * r),
        style = Stroke(s * 0.06f, cap = StrokeCap.Round),
    )
}

private fun DrawScope.personWave(c: Color) {
    val s = size.width
    val st = Stroke(s * 0.022f, cap = StrokeCap.Round)
    drawCircle(c, s * 0.075f, Offset(s * 0.43f, s * 0.42f), style = st)
    drawArc(c, 180f, 180f, false, Offset(s * 0.3f, s * 0.54f), Size(s * 0.26f, s * 0.2f), style = st)
    for (r in listOf(0.08f, 0.15f)) drawArc(
        c, -45f, 90f, false, Offset(s * (0.54f - r), s * (0.44f - r)), Size(s * 2 * r, s * 2 * r), style = st,
    )
}
