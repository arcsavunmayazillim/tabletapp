package com.takipsanplus.rfidtablet.presentation.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.google.gson.JsonObject
import com.takipsanplus.rfidtablet.R
import com.takipsanplus.rfidtablet.data.local.UserPreferences
import com.takipsanplus.rfidtablet.domain.operation.SupportEndpoint
import com.takipsanplus.rfidtablet.presentation.common.AppLanguage
import com.takipsanplus.rfidtablet.presentation.common.ServiceLocator
import com.takipsanplus.rfidtablet.presentation.common.localizedString
import com.takipsanplus.rfidtablet.presentation.theme.ExecutiveInk
import com.takipsanplus.rfidtablet.presentation.theme.ExecutiveMuted
import com.takipsanplus.rfidtablet.presentation.theme.PrimaryBlue
import kotlinx.coroutines.launch

@Composable
internal fun HomeNotifications(language: AppLanguage) {
    val context = LocalContext.current
    val preferences = remember { UserPreferences(context.applicationContext) }
    val repository = remember { ServiceLocator.provideSupportRepository() }
    val scope = rememberCoroutineScope()
    var messages by remember { mutableStateOf<List<JsonObject>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var open by remember { mutableStateOf(false) }
    val missingSessionText = localizedString(R.string.notifications_session_missing, language)
    val loadErrorText = localizedString(R.string.notifications_load_error, language)

    LaunchedEffect(Unit) {
        val token = preferences.getSessionToken()
        if (token == null) {
            error = missingSessionText
        } else {
            repository.execute(token, SupportEndpoint.NOTIFICATIONS)
                .onSuccess { root ->
                    messages = root.get("data")?.takeIf { it.isJsonArray }?.asJsonArray
                        ?.mapNotNull { it.takeIf { value -> value.isJsonObject }?.asJsonObject }.orEmpty()
                }
                .onFailure { error = it.message ?: loadErrorText }
        }
        loading = false
    }

    val unread = messages.count { it.value("read_mobile") != "1" }
    Box {
        IconButton(onClick = { open = true }) {
            Icon(Icons.Filled.Notifications,
                contentDescription = localizedString(R.string.notifications_title, language), tint = PrimaryBlue)
        }
        if (unread > 0) {
            Box(
                modifier = Modifier.align(Alignment.TopEnd).size(17.dp)
                    .background(Color(0xFFB42318), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Text(if (unread > 9) "9+" else unread.toString(), color = Color.White,
                    style = MaterialTheme.typography.labelSmall)
            }
        }
    }

    if (open) {
        Dialog(onDismissRequest = { open = false }) {
            Surface(
                modifier = Modifier.fillMaxWidth().heightIn(max = (LocalConfiguration.current.screenHeightDp * 0.8f).dp),
                shape = RoundedCornerShape(24.dp), color = Color.White
            ) {
                Column(Modifier.padding(20.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(localizedString(R.string.notifications_title, language), style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold, color = ExecutiveInk)
                        TextButton(onClick = { open = false }) {
                            Text(localizedString(R.string.notifications_close, language))
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    if (loading) CircularProgressIndicator(color = PrimaryBlue)
                    else if (error != null) Text(error.orEmpty(), color = Color(0xFFB42318))
                    else if (messages.isEmpty()) Text(localizedString(R.string.notifications_empty, language), color = ExecutiveMuted,
                        modifier = Modifier.padding(vertical = 24.dp))
                    else LazyColumn {
                        items(messages) { message ->
                            val id = message.value("id")
                            val read = message.value("read_mobile") == "1"
                            val key = when (language) {
                                AppLanguage.ENGLISH -> "message_en"
                                AppLanguage.SPANISH -> "message_es"
                                AppLanguage.FRENCH -> "message_fr"
                                AppLanguage.VIETNAMESE -> "message_vn"
                                AppLanguage.TURKISH -> "message"
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth()
                                    .clickable(enabled = !read && id.isNotBlank()) {
                                        val token = preferences.getSessionToken() ?: return@clickable
                                        scope.launch {
                                            repository.execute(token, SupportEndpoint.MARK_NOTIFICATION_READ,
                                                mapOf("notificationID" to id))
                                                .onSuccess {
                                                    messages = messages.map { row ->
                                                        if (row.value("id") == id) row.deepCopy().apply { addProperty("read_mobile", 1) }
                                                        else row
                                                    }
                                                }.onFailure { error = it.message }
                                        }
                                    }
                                    .padding(vertical = 14.dp),
                                verticalAlignment = Alignment.Top
                            ) {
                                if (read) Icon(Icons.Filled.Check, contentDescription = null, tint = ExecutiveMuted,
                                    modifier = Modifier.size(18.dp))
                                else Box(Modifier.size(10.dp).background(PrimaryBlue, CircleShape))
                                Text(message.value(key).ifBlank { message.value("message") },
                                    modifier = Modifier.padding(start = 14.dp), color = ExecutiveInk)
                            }
                            HorizontalDivider(color = Color(0xFFE2E8F0))
                        }
                    }
                }
            }
        }
    }
}

private fun JsonObject.value(key: String): String =
    get(key)?.takeUnless { it.isJsonNull }?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
