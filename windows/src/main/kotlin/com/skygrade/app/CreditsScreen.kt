package com.skygrade.app

import com.skygrade.app.res.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import org.jetbrains.compose.resources.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private class Credit(val name: String, val what: String, val link: String)

private const val SOURCE = "https://github.com/tobyhome12345-commits/Video-Editor"

private val credits = listOf(
    Credit("Gyroflow", "The stabilising engine. © Adrian Eddy and the Gyroflow contributors, GPLv3 or later with an app store exception.", "https://github.com/gyroflow/gyroflow"),
    Credit("telemetry-parser", "Reads the gyro data in your clips. © Adrian Eddy, MIT or Apache 2.0.", "https://github.com/AdrianEddy/telemetry-parser"),
    Credit("Gyroflow lens profiles", "Made by the Gyroflow community.", "https://github.com/gyroflow/lens_profiles"),
    Credit("FFmpeg", "Opens, plays and saves videos. © The FFmpeg developers, GPLv3 or later in this build.", "https://ffmpeg.org"),
    Credit("x264 and x265", "Save videos on PCs without a video encoder in their graphics card. © VideoLAN and MulticoreWare, GPLv2 or later.", "https://www.videolan.org/developers/x264.html"),
    Credit("ANGLE", "Talks to your graphics card. © The ANGLE Project Authors, BSD.", "https://github.com/google/angle"),
    Credit("Compose Multiplatform and Skia", "Draw everything you see. © JetBrains and Google, Apache 2.0 and BSD.", "https://github.com/JetBrains/compose-multiplatform"),
    Credit("JavaCPP, LWJGL and JNA", "Connect all of these parts. Apache 2.0 and BSD.", "https://github.com/bytedeco/javacpp"),
    Credit("OpenJDK", "Runs the app. © Oracle and the OpenJDK contributors, GPLv2 with the Classpath Exception.", "https://openjdk.org"),
    Credit("Roboto", "The letters. © Google, SIL Open Font License.", "https://github.com/googlefonts/roboto-3-classic"),
    Credit("Kotlin", "© JetBrains and the Kotlin contributors, Apache 2.0.", "https://github.com/JetBrains/kotlin"),
)

/** Who made the parts of this app, and the licences they come with. */
@Composable
fun CreditsScreen(onBack: () -> Unit) {
    val links = LocalUriHandler.current
    var licences by remember { mutableStateOf<List<String>?>(null) }
    var showLicences by remember { mutableStateOf(false) }
    LaunchedEffect(showLicences) {
        // Split into paragraphs, because it's far too long to lay out in one go.
        if (showLicences && licences == null) licences = withContext(Dispatchers.IO) {
            listOf("LICENSE", "licences.txt", "licences-pc.txt").flatMap { (Windows::class.java.getResource("/licences/$it")?.readText().orEmpty()).replace("\r", "").split(Regex("\n\\s*\n")) }.filter { it.isNotBlank() }
        }
    }
    fun open(link: String) { runCatching { links.openUri(link) } }
    OnEsc(action = onBack)
    LazyColumn(Modifier.fillMaxSize().background(Ink), contentPadding = PaddingValues(start = 24.dp, end = 24.dp, bottom = 32.dp)) {
        item {
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onBack, Modifier.offset(x = (-12).dp)) { Icon(painterResource(Res.drawable.ic_back), "Back", tint = Color.White) }
                Text("Credits", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Medium)
            }
            Spacer(Modifier.height(8.dp))
            Text("SkyGrade is free software. You may use it, share it and change it under the GNU General Public License, version 3 or later. It comes with no warranty.",
                color = Color.White.copy(alpha = 0.85f), fontSize = 15.sp, lineHeight = 22.sp)
            Text("Get the source code", Modifier.clickable(role = Role.Button) { open(SOURCE) }.padding(vertical = 14.dp), color = Amber, fontSize = 15.sp)
            HorizontalDivider(color = Color.White.copy(alpha = 0.12f))
        }
        items(credits) { credit ->
            Column(Modifier.fillMaxWidth().clickable(role = Role.Button) { open(credit.link) }.padding(vertical = 12.dp)) {
                Text(credit.name, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Medium)
                Text(credit.what, color = Mist, fontSize = 14.sp, lineHeight = 20.sp)
            }
        }
        item {
            TextButton({ showLicences = !showLicences }, contentPadding = PaddingValues(0.dp)) {
                Text(if (showLicences) "Hide the licences" else "Show all licences", fontSize = 15.sp)
            }
        }
        if (showLicences) items(licences ?: listOf("Opening\u2026")) {
            Text(it, Modifier.padding(bottom = 10.dp), color = Mist, fontSize = 11.sp, lineHeight = 15.sp, fontFamily = FontFamily.Monospace)
        }
    }
}
