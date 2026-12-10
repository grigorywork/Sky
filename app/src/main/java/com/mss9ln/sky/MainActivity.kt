package com.mss9ln.sky

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(
                primary = Color(0xFF1765AE),
                surface = Color(0xFFF3F8FD),
            )) {
                var aboutOpen by rememberSaveable { mutableStateOf(false) }
                Surface(Modifier.fillMaxSize()) {
                    Column(
                        Modifier.safeDrawingPadding(),
                        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.displayMedium)
                        Button(onClick = { aboutOpen = true }) {
                            Text(stringResource(R.string.about))
                        }
                    }
                }
                if (aboutOpen) {
                    AlertDialog(
                        onDismissRequest = { aboutOpen = false },
                        title = { Text(stringResource(R.string.app_name)) },
                        text = { Text(stringResource(R.string.author)) },
                        confirmButton = {
                            Button(onClick = { aboutOpen = false }) {
                                Text(stringResource(R.string.done))
                            }
                        },
                    )
                }
            }
        }
    }
}
