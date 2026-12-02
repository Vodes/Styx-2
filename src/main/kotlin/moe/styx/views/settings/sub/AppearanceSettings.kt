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
import moe.styx.Main.isUiModeDark
import moe.styx.Main.useMonoFont
import moe.styx.common.compose.components.misc.Toggles
import moe.styx.common.compose.settings

@Composable
fun AppearanceSettings() {
    var darkMode by remember { isUiModeDark }
    var monoFont by remember { useMonoFont }
    var displayNames by remember { mutableStateOf(settings["display-names", false]) }

    Text(
        "Note that these may not fully apply until you go in and out of an anime screen.\nThis is a bug in a 3rd party library and will be fixed in a later update.",
        style = MaterialTheme.typography.labelMedium,
        modifier = Modifier.padding(10.dp, 5.dp)
    )

    Row(Modifier.fillMaxWidth()) {
        Toggles.ContainerSwitch(
            "Darkmode",
            modifier = Modifier.weight(1f),
            value = darkMode,
            paddingValues = Toggles.rowStartPadding
        ) { darkMode = it.also { settings["darkmode"] = it } }

        Toggles.ContainerSwitch(
            "Mono Font",
            modifier = Modifier.weight(1f),
            value = monoFont,
            paddingValues = Toggles.rowEndPadding
        ) { monoFont = it.also { settings["mono-font"] = it } }
    }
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
