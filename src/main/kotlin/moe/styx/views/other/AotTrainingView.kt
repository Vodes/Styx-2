package moe.styx.views.other

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import moe.styx.Styx_2.BuildConfig
import moe.styx.common.compose.components.AppFont
import moe.styx.common.compose.components.AppShapes
import moe.styx.common.compose.components.layout.MainScaffold
import moe.styx.common.compose.navigation.Screen

internal class AotTrainingView(private val onDone: () -> Unit) : Screen {
    @Composable
    override fun Content() {
        // Warm up both bundled font families during AOT training.
        AppFont.OpenSans()
        AppFont.JetbrainsMono()

        LaunchedEffect(Unit) {
            delay(2500)
            onDone()
        }

        MainScaffold(title = BuildConfig.APP_NAME, addPopButton = false, addAnimatedTitleBackground = true) {
            Row(Modifier.fillMaxSize()) {
                NavigationRail {
                    NavigationRailItem(
                        selected = true,
                        onClick = {},
                        icon = { Icon(Icons.Filled.Home, contentDescription = null) },
                        label = { Text("Home") }
                    )
                    NavigationRailItem(
                        selected = false,
                        onClick = {},
                        icon = { Icon(Icons.Filled.Settings, contentDescription = null) },
                        label = { Text("Settings") }
                    )
                }
                Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = "", onValueChange = {}, label = { Text("Search") }, singleLine = true)
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(140.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(6) { index ->
                            Card(shape = AppShapes.medium) {
                                Column(Modifier.padding(12.dp)) {
                                    Text("Item $index", style = MaterialTheme.typography.titleMedium)
                                    Text("Training", style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
