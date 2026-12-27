package com.aegis.app

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue

class MainActivity : AppCompatActivity() {
    private var openUpdateRequested by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent?.getBooleanExtra(AegisUpdateNotifier.EXTRA_OPEN_UPDATE_DIALOG, false) == true) {
            openUpdateRequested = true
        }
        AegisUpdateNotifier.syncSchedule(this)

        val prefs = getSharedPreferences("aegis_prefs", Context.MODE_PRIVATE)
        val hasSavedTheme = prefs.contains("dark_theme")
        val savedDarkTheme = prefs.getBoolean("dark_theme", false)

        setContent {
            val systemDark = isSystemInDarkTheme()
            var darkTheme by rememberSaveable {
                mutableStateOf(if (hasSavedTheme) savedDarkTheme else systemDark)
            }

            LaunchedEffect(darkTheme) {
                if (darkTheme) {
                    enableEdgeToEdge(
                        statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
                        navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
                    )
                } else {
                    enableEdgeToEdge(
                        statusBarStyle = SystemBarStyle.light(
                            android.graphics.Color.TRANSPARENT,
                            android.graphics.Color.TRANSPARENT,
                        ),
                        navigationBarStyle = SystemBarStyle.light(
                            android.graphics.Color.TRANSPARENT,
                            android.graphics.Color.TRANSPARENT,
                        ),
                    )
                }
            }

            AegisTheme(darkTheme = darkTheme) {
                AegisAppScreen(
                    darkTheme = darkTheme,
                    onToggleTheme = {
                        val next = !darkTheme
                        darkTheme = next
                        prefs.edit().putBoolean("dark_theme", next).apply()
                    },
                    openUpdateRequested = openUpdateRequested,
                    onConsumeOpenUpdate = { openUpdateRequested = false },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(AegisUpdateNotifier.EXTRA_OPEN_UPDATE_DIALOG, false)) {
            openUpdateRequested = true
        }
    }
}
