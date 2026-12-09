package com.cpanoe.androidide

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.cpanoe.androidide.ui.AndroidIdeNavHost
import com.cpanoe.androidide.ui.AndroidIdeTheme

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val container = (application as AndroidIdeApp).container
        setContent {
            AndroidIdeTheme {
                AndroidIdeNavHost(container)
            }
        }
    }
}
