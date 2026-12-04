package com.takipsanplus.rfidtablet.presentation.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.takipsanplus.rfidtablet.presentation.common.AppLanguage
import com.takipsanplus.rfidtablet.presentation.common.PremiumScreenBackdrop

@Composable
fun ModulePlaceholderScreen(
    language: AppLanguage,
    titleProvider: (AppLanguage) -> String
) {
    Box(Modifier.fillMaxSize()) {
        PremiumScreenBackdrop()
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Box(Modifier.background(Brush.linearGradient(listOf(Color(0xFF09234D), Color(0xFF1557C8))), RoundedCornerShape(24.dp)).padding(horizontal = 40.dp, vertical = 28.dp)) {
                Text(text = titleProvider(language), style = MaterialTheme.typography.headlineMedium, color = Color.White)
            }
        }
    }
}
