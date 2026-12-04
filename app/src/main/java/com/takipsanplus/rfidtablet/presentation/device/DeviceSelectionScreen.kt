package com.takipsanplus.rfidtablet.presentation.device

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.takipsanplus.rfidtablet.R
import com.takipsanplus.rfidtablet.presentation.common.AppLanguage
import com.takipsanplus.rfidtablet.presentation.common.PremiumScreenBackdrop
import com.takipsanplus.rfidtablet.presentation.common.localizedString
import com.takipsanplus.rfidtablet.presentation.theme.PrimaryBlue

private val DeviceBg   = Color(0xFFF3F4F9)
private val DeviceDark = Color(0xFF000842)
private val DeviceBlue = Color(0xFF2B7CB0)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeviceSelectionScreen(
    uiState: DeviceSelectionUiState,
    language: AppLanguage,
    onDeviceSelected: (Int) -> Unit,
    onContinueClick: () -> Unit
) {
    val boxDevices = remember(uiState.devices) {
        uiState.devices.filter { it.deviceType.contains("box", ignoreCase = true) }
    }

    val isWide = LocalConfiguration.current.smallestScreenWidthDp >= 600

    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        PremiumScreenBackdrop()

        Image(
            painter = painterResource(id = R.drawable.bg_pat3),
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
            alignment = BiasAlignment(
                horizontalBias = if (isWide) -0.8f else -0.5f,
                verticalBias = 0f
            ),
            contentScale = ContentScale.Crop,
            alpha = if (isWide) 0.45f else 0.6f
        )

        Box(
            modifier = Modifier
                .fillMaxWidth(if (isWide) 0.74f else 0.9f)
                .widthIn(max = 640.dp)
                .shadow(elevation = 18.dp, shape = RoundedCornerShape(30.dp))
                .clip(RoundedCornerShape(30.dp))
                .background(Color(0xFFF8FBFF)),
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(0.dp)
            ) {
                Box(Modifier.fillMaxWidth().background(Brush.linearGradient(listOf(Color(0xFF09234D), Color(0xFF1557C8)))).padding(horizontal = 30.dp, vertical = if (isWide) 28.dp else 22.dp)) {
                    Column {
                        Text(localizedString(R.string.device_brand_label, language), color = Color(0xFF9EC9FF), fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        Spacer(Modifier.height(12.dp))
                        Text(localizedString(R.string.device_selection_subtitle, language), color = Color.White, fontWeight = FontWeight.Bold, fontSize = if (isWide) 26.sp else 21.sp, lineHeight = if (isWide) 32.sp else 27.sp)
                    }
                }
                Column(Modifier.fillMaxWidth().padding(horizontal = if (isWide) 30.dp else 20.dp, vertical = 24.dp)) {

                if (uiState.isLoading) {
                    Box(
                        modifier = Modifier.fillMaxWidth().height(100.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(color = PrimaryBlue)
                    }
                } else if (boxDevices.isEmpty()) {
                    Box(
                        modifier = Modifier.fillMaxWidth().height(100.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = localizedString(R.string.no_box_devices_found, language),
                            fontSize = if (isWide) 18.sp else 15.sp,
                            color = Color(0xFF5F6B7A),
                            textAlign = TextAlign.Center
                        )
                    }
                } else {
                    Text(localizedString(R.string.select_device_placeholder, language), color = Color(0xFF53657B), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(12.dp))
                    Column(Modifier.fillMaxWidth().heightIn(max = 320.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        boxDevices.forEach { device ->
                            val selected = device.id == uiState.selectedDeviceId
                            val shape = RoundedCornerShape(18.dp)
                            Row(
                                Modifier.fillMaxWidth().clip(shape).background(if (selected) Color(0xFFE6F0FF) else Color.White)
                                    .border(if (selected) 2.dp else 1.dp, if (selected) DeviceBlue else Color(0xFFDCE5F0), shape)
                                    .clickable { onDeviceSelected(device.id) }.padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(Modifier.size(42.dp).clip(RoundedCornerShape(12.dp)).background(if (selected) DeviceBlue else Color(0xFFEAF2FC)), contentAlignment = Alignment.Center) {
                                    Text(localizedString(R.string.device_rf_badge, language), color = if (selected) Color.White else DeviceBlue, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                }
                                Column(Modifier.weight(1f).padding(start = 14.dp)) {
                                    Text(device.name, color = DeviceDark, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                                    Text(device.ipAddress, color = Color(0xFF64748B), fontSize = 13.sp)
                                }
                                if (selected) Icon(Icons.Default.Check, contentDescription = null, tint = DeviceBlue)
                            }
                        }
                    }

                    Spacer(Modifier.height(if (isWide) 24.dp else 18.dp))

                    Button(
                        onClick = onContinueClick,
                        enabled = uiState.selectedDeviceId != null,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(if (isWide) 56.dp else 52.dp),
                        shape = RoundedCornerShape(32.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = PrimaryBlue)
                    ) {
                        Text(
                            text = localizedString(R.string.continue_action, language),
                            fontWeight = FontWeight.Bold,
                            fontSize = if (isWide) 18.sp else 16.sp,
                            color = Color.White
                        )
                    }
                }
                }
            }
        }
    }
}
