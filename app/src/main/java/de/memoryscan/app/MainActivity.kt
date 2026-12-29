package de.memoryscan.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import de.memoryscan.app.ui.AppNavigation
import de.memoryscan.app.ui.theme.MemoryScanTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MemoryScanTheme { AppNavigation() }
        }
    }
}
