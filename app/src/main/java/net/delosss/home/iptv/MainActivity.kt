package net.delosss.home.iptv

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import net.delosss.home.iptv.ui.App
import net.delosss.home.iptv.ui.SottpTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            SottpTheme { App() }
        }
    }
}
