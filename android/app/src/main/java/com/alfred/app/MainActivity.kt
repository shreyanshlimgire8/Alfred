package com.alfred.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashReporter.install(this)
        val previousRun = CrashReporter.pendingReport(this)
        setContent {
            var report by rememberSaveable { mutableStateOf(previousRun) }
            AlfredApp()
            report?.let { text ->
                CrashDialog(text) {
                    CrashReporter.clear(this@MainActivity)
                    report = null
                }
            }
        }
    }
}
