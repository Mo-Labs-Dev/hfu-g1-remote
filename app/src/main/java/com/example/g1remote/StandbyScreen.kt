package com.example.g1remote

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.*
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

// app colours (unchanged)
private val SGreen = Color(0xFF087B39)
private val SDark = Color(0xFF2D3337)
private val SMuted = Color(0xFF657078)
private val SLight = Color(0xFF8A9398)
private val SLine = Color(0xFFD6DAD8)
private val SBack = Color(0xFFF5F7F6)

/** After this long on Home without a touch, the standby page appears. */
const val STANDBY_AFTER_MS = 3 * 60 * 1000L

/**
 * Standby page in the style of the Robo Studio start page: title + status on the left, G1 on the
 * right (gently floating). Appears when the app was on Home for 3 minutes without a touch.
 * Touch anywhere -> [onWake] (back to Home).
 */
@Composable
fun StandbyScreen(
    visible: Boolean,
    german: Boolean,
    battery: G1StudioSync.Battery,
    backendOnline: Boolean?,
    onWake: () -> Unit
) {
    fun t(en: String, de: String) = if (german) de else en

    AnimatedVisibility(visible = visible, enter = fadeIn(tween(900)), exit = fadeOut(tween(400))) {
        // status line like the Studio start page, cycling slowly
        val lines = listOf(
            t("SYSTEM READY", "SYSTEM BEREIT"),
            t("G1 IS WAITING FOR YOU", "G1 WARTET AUF DICH"),
            t("ASK ME ANYTHING", "FRAG MICH ETWAS")
        )
        var line by remember { mutableStateOf(0) }
        LaunchedEffect(Unit) {
            while (true) {
                delay(3500L)
                line = (line + 1) % lines.size
            }
        }
        val anim = rememberInfiniteTransition(label = "standby")
        val float by anim.animateFloat(
            initialValue = -10f, targetValue = 10f,
            animationSpec = infiniteRepeatable(tween(3200, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "float"
        )
        val sway by anim.animateFloat(
            initialValue = -1.5f, targetValue = 1.5f,
            animationSpec = infiniteRepeatable(tween(5200, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "sway"
        )
        val pulse by anim.animateFloat(
            initialValue = 0.35f, targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(1300), RepeatMode.Reverse),
            label = "pulse"
        )

        Box(
            Modifier
                .fillMaxSize()
                .background(Color.White)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onWake() }
        ) {
            // HFU logo top left
            Image(
                painter = painterResource(R.drawable.hfu_logo),
                contentDescription = "HFU",
                contentScale = ContentScale.Fit,
                modifier = Modifier.padding(start = 48.dp, top = 32.dp).height(52.dp)
            )

            Row(
                Modifier.fillMaxSize().padding(horizontal = 64.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // ---------------- left: text
                Column(Modifier.weight(0.48f)) {
                    Box(Modifier.width(48.dp).height(3.dp).background(SGreen))
                    Spacer(Modifier.height(26.dp))
                    Text(
                        t("ROBOT ENGINEERING PLATFORM · HFU", "ROBOTER-ENGINEERING-PLATTFORM · HFU"),
                        fontSize = 12.sp, color = SLight, letterSpacing = 2.sp, fontWeight = FontWeight.Medium
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "Robo Studio",
                        fontSize = 60.sp, color = SDark, fontWeight = FontWeight.Bold, letterSpacing = (-1.5).sp
                    )
                    Spacer(Modifier.height(14.dp))
                    Text(
                        t(
                            "Meet G1 – the humanoid robot of the HFU robotics lab. It talks, guides you through the lab and shows what robots can do.",
                            "Das ist G1 – der humanoide Roboter des HFU-Robotiklabors. Er spricht, führt dich durchs Labor und zeigt, was Roboter können."
                        ),
                        fontSize = 18.sp, color = SMuted, lineHeight = 27.sp
                    )
                    Spacer(Modifier.height(34.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.size(9.dp).clip(CircleShape)
                                .background(if (backendOnline == true) SGreen else Color(0xFFB5BABD))
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(lines[line], fontSize = 13.sp, color = Color(0xFF566168), letterSpacing = 2.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Spacer(Modifier.height(16.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val parts = buildList {
                            add("G1-29DOF")
                            add(if (backendOnline == true) t("Connected", "Verbunden") else t("Offline", "Offline"))
                            battery.soc?.let { add(t("Battery", "Akku") + " ${it.toInt()} %") }
                        }
                        parts.forEachIndexed { i, p ->
                            if (i > 0) {
                                Spacer(Modifier.width(12.dp))
                                Box(Modifier.width(1.dp).height(12.dp).background(SLine))
                                Spacer(Modifier.width(12.dp))
                            }
                            Text(p, fontSize = 12.sp, color = SLight, letterSpacing = 1.sp)
                        }
                    }
                }

                // ---------------- right: G1, gently floating
                Box(Modifier.weight(0.52f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                    Box(
                        Modifier.fillMaxHeight(0.78f).aspectRatio(1f).clip(CircleShape).background(SBack)
                    )
                    Image(
                        painter = painterResource(R.drawable.g1_standby),
                        contentDescription = "Unitree G1",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxHeight(0.86f)
                            .graphicsLayer {
                                translationY = float * density
                                rotationZ = sway
                            }
                    )
                }
            }

            // touch hint at the bottom
            Text(
                "👆  " + t("Touch the screen to start", "Bildschirm berühren zum Starten"),
                fontSize = 20.sp, color = SGreen, fontWeight = FontWeight.Bold,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 36.dp).alpha(pulse)
            )
        }
    }
}
