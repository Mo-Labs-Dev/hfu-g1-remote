package com.example.g1remote

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

// app colours (unchanged)
private val WGreen = Color(0xFF087B39)

/** How long the welcome screen stays before the app shows Home again. */
private const val WELCOME_MS = 6_000L

/**
 * Full-screen welcome: when G1's webcam greeter greets a visitor, the whole screen shows the
 * HFU logo + "WELCOME" for a few seconds, then [onFinished] -> Home.
 * Shown once per greeting (visit id from G1 Studio). Tap anywhere to go Home right away.
 */
@Composable
fun VisitorWelcomePage(german: Boolean, onFinished: () -> Unit) {
    var lastId by remember { mutableStateOf(-1) }       // -1 = first poll (do not show an old visit)
    var showing by remember { mutableStateOf(false) }
    var shownAt by remember { mutableStateOf(0L) }

    LaunchedEffect(Unit) {
        while (isActive) {
            val v = runCatching { G1GreeterApi.state().visit }.getOrNull()
            if (v != null) {
                // new greeting -> show (an active visit at app start is shown too)
                if (v.id != lastId && v.active) {
                    showing = true
                    shownAt = System.currentTimeMillis()
                }
                lastId = v.id
            }
            if (showing && System.currentTimeMillis() - shownAt >= WELCOME_MS) {
                showing = false
                onFinished()
            }
            delay(700L)
        }
    }

    AnimatedVisibility(
        visible = showing,
        enter = fadeIn(tween(500)) + scaleIn(tween(500), initialScale = 0.96f),
        exit = fadeOut(tween(600))
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(WGreen)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                    showing = false
                    onFinished()
                },
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Surface(color = Color.White, shape = RoundedCornerShape(28.dp), shadowElevation = 6.dp) {
                    Image(
                        painter = painterResource(R.drawable.hfu_logo),
                        contentDescription = "HFU",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.padding(horizontal = 40.dp, vertical = 28.dp).width(320.dp).height(118.dp)
                    )
                }
                Spacer(Modifier.height(44.dp))
                Text(
                    if (german) "WILLKOMMEN" else "WELCOME",
                    color = Color.White, fontSize = 72.sp, fontWeight = FontWeight.Bold, letterSpacing = 6.sp
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    if (german) "im Robotiklabor der HFU" else "to the HFU Robotics Lab",
                    color = Color.White.copy(alpha = 0.9f), fontSize = 28.sp, textAlign = TextAlign.Center
                )
            }
        }
    }
}
