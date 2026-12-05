package com.example.augmented_reality

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.example.augmented_reality.presentation.navigation.ArHearingApp
import com.example.augmented_reality.presentation.theme.ArHearingTheme
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)-
        enableEdgeToEdge()
        setContent {
            ArHearingTheme {
                ArHearingApp()
            }
        }
    }
}
