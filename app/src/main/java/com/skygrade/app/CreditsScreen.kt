package com.skygrade.app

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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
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
    Credit("AndroidX Media3 and Jetpack Compose", "Playing, saving and showing things. © The Android Open Source Project, Apache 2.0.", "https://github.com/androidx/media"),
    Credit("Jost, Cinzel, Bebas Neue and Caveat", "The lettering in titles. © their authors, SIL Open Font License 1.1.", "https://fonts.google.com"),
    Credit("Kotlin", "© JetBrains and the Kotlin contributors, Apache 2.0.", "https://github.com/JetBrains/kotlin"),
)

/** Who made the parts of this app, and the licences they come with. */
@Composable
fun CreditsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val links = LocalUriHandler.current
    var licences by remember { mutableStateOf<List<String>?>(null) }
    var showLicences by remember { mutableStateOf(false) }
    LaunchedEffect(showLicences) {
        // Split into paragraphs, because it's far too long to lay out in one go.
        if (showLicences && licences == null) licences = withContext(Dispatchers.IO) {
            listOf("LICENSE", "licences-fonts.txt", "licences.txt").flatMap { context.assets.open(it).bufferedReader().readText().split(Regex("\n\\s*\n")) }.filter { it.isNotBlank() }
        }
    }
    fun open(link: String) { runCatching { links.openUri(link) } }
    LazyColumn(Modifier.fillMaxSize().background(Ink).safeDrawingPadding(), contentPadding = PaddingValues(start = 24.dp, end = 24.dp, bottom = 32.dp)) {
        item {
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onBack, Modifier.offset(x = (-12).dp)) { Icon(painterResource(R.drawable.ic_back), "Back", tint = Color.White) }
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
