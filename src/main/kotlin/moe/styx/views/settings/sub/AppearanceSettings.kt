package moe.styx.views.settings.sub

import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.russhwolf.settings.get
import com.russhwolf.settings.set
import moe.styx.Main.densityScale
import moe.styx.Main.themeMode
import moe.styx.Main.useMonoFont
import moe.styx.common.compose.components.misc.Toggles
import moe.styx.common.compose.settings

private val themeChoices = listOf("System", "Light", "Dark")

@Composable
fun AppearanceSettings() {
    var selectedTheme by remember { themeMode }
    var monoFont by remember { useMonoFont }
    var displayNames by remember { mutableStateOf(settings["display-names", false]) }

    Toggles.ContainerRadioSelect(
        "Theme",
        value = selectedTheme,
        choices = themeChoices
    ) {
        selectedTheme = it
        settings["theme"] = it
    }
    Toggles.ContainerSwitch(
        "Mono Font",
        value = monoFont
    ) { monoFont = it.also { settings["mono-font"] = it } }
    WindowScaleSetting()
    Toggles.ContainerSwitch("Show names by default", value = displayNames) {
        displayNames = it
        settings["display-names"] = it
    }
    Spacer(Modifier.height(5.dp))
}

@Composable
fun WindowScaleSetting(modifier: Modifier = Modifier.fillMaxWidth()) {
    var densityScale by remember { densityScale }
    Toggles.ContainerStepper(
        title = "Window Scale: $densityScale",
        modifier = modifier,
        decreaseTooltip = "Decrease Scale",
        increaseTooltip = "Increase Scale",
        onDecrease = {
            val newScale = densityScale - 0.25f
            settings["density-scale"] = newScale
            densityScale = newScale
        },
        onIncrease = {
            val newScale = densityScale + 0.25f
            settings["density-scale"] = newScale
            densityScale = newScale
        }
    )
}
