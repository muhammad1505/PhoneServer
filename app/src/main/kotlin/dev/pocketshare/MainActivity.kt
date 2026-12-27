package dev.pocketshare

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import dagger.hilt.android.AndroidEntryPoint
import dev.pocketshare.ui.AppRoot
import dev.pocketshare.ui.theme.PocketShareTheme

@AndroidEntryPoint
class MainActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        // Leave the branded launch window behind before the first content frame.
        setTheme(R.style.Theme_PocketShare)
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // The app opens straight from the launch window: the animated splash added ~0.8 s to
        // every cold start without doing any work.
        setContent {
            PocketShareTheme {
                AppRoot()
            }
        }
    }
}
