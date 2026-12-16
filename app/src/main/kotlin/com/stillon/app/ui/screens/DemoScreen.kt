package com.stillon.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.stillon.app.domain.extract.IncomingMessage
import com.stillon.app.ui.StillOnViewModel
import com.stillon.app.ui.components.stillOnNeoShadow
import com.stillon.app.ui.theme.AccentMint
import com.stillon.app.ui.theme.BurgundyInk
import com.stillon.app.ui.theme.ButterSurface
import com.stillon.app.ui.theme.CancelledRed
import com.stillon.app.ui.theme.CoralAccent
import com.stillon.app.ui.theme.OutlineDark
import com.stillon.app.ui.theme.SageCanvas
import com.stillon.app.ui.theme.SurfaceDark
import com.stillon.app.ui.theme.SurfaceElevatedDark

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DemoScreen(
  viewModel: StillOnViewModel,
  onBack: () -> Unit,
) {
  val demoLog by viewModel.demoLog.collectAsStateWithLifecycle()
  var chatTitle by remember { mutableStateOf("CSE Final Year") }
  var sender by remember { mutableStateOf("Karthik") }
  var customText by remember { mutableStateOf("") }

  Scaffold(
    containerColor = Color.Transparent,
    topBar = {
      TopAppBar(
        colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
        navigationIcon = {
          IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = BurgundyInk)
          }
        },
        title = {
          Column {
            Text("Demo Mode (Pipeline Injector)", fontWeight = FontWeight.ExtraBold, color = BurgundyInk)
            Text(
              "Runs real EventExtractor + CommitmentPipeline + Room",
              style = MaterialTheme.typography.labelSmall,
              color = BurgundyInk.copy(alpha = 0.78f),
            )
          }
        },
        actions = {
          IconButton(onClick = { viewModel.clearDemoData() }) {
            Icon(Icons.Rounded.DeleteSweep, contentDescription = "Clear Demo Data", tint = CoralAccent)
          }
        },
      )
    },
  ) { padding ->
    LazyColumn(
      modifier = Modifier.fillMaxSize().padding(padding),
      contentPadding = PaddingValues(16.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      item {
        Text(
          "One-Tap Scenarios",
          style = MaterialTheme.typography.titleSmall,
          fontWeight = FontWeight.Bold,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }

      item {
        ScenarioButton(
          title = "1. Review Created → Shifted to Monday",
          subtitle = "\"Review on Friday 10 AM\" then \"Review shifted to Monday\"",
          onClick = {
            val now = System.currentTimeMillis()
            viewModel.injectDemoSequence(
              listOf(
                IncomingMessage("com.whatsapp", "CSE Final Year", "Dr. Priya", "Review on Friday 10 AM", now),
                IncomingMessage("com.whatsapp", "CSE Final Year", "Karthik", "Review shifted to Monday", now + 180_000L),
              )
            )
          },
        )
      }

      item {
        ScenarioButton(
          title = "2. Tanglish Shift + Venue Move",
          subtitle = "\"naalaiku 4 maniku demo iruku\" → \"demo Room 302 ku shift aayiduchu\"",
          onClick = {
            val now = System.currentTimeMillis()
            viewModel.injectDemoSequence(
              listOf(
                IncomingMessage("com.whatsapp", "Project Team", "Arun", "naalaiku 4 maniku demo iruku in Lab 1", now),
                IncomingMessage("com.whatsapp", "Project Team", "Arun", "demo Room 302 ku shift aayiduchu", now + 240_000L),
              )
            )
          },
        )
      }

      item {
        ScenarioButton(
          title = "3. Ambiguous Conflict → Needs Review",
          subtitle = "Two reviews in same chat + \"Review shifted to Monday\"",
          onClick = {
            val now = System.currentTimeMillis()
            viewModel.injectDemoSequence(
              listOf(
                IncomingMessage("com.whatsapp", "Lab Group", "Lead", "Sprint Review on Friday 10 AM", now),
                IncomingMessage("com.whatsapp", "Lab Group", "Lead", "Design Review on Thursday 2 PM", now + 150_000L),
                IncomingMessage("com.whatsapp", "Lab Group", "Lead", "Review shifted to Monday", now + 300_000L),
              )
            )
          },
        )
      }

      item {
        ScenarioButton(
          title = "4. Cancellation + Duplicate Notification Test",
          subtitle = "Posts \"Team standup cancelled today\" twice to verify dedupe",
          onClick = {
            val now = System.currentTimeMillis()
            viewModel.injectDemoSequence(
              listOf(
                IncomingMessage("com.whatsapp", "Standup", "Maya", "Team standup today 10:30 AM", now),
                IncomingMessage("com.whatsapp", "Standup", "Maya", "Team standup cancelled today", now + 180_000L),
                IncomingMessage("com.whatsapp", "Standup", "Maya", "Team standup cancelled today", now + 185_000L),
              )
            )
          },
        )
      }

      item {
        Card(
          modifier = Modifier.fillMaxWidth().stillOnNeoShadow(),
          colors = CardDefaults.cardColors(containerColor = ButterSurface),
          border = BorderStroke(1.5.dp, BurgundyInk),
          shape = RoundedCornerShape(16.dp),
        ) {
          Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
              "Custom Message Injector",
              style = MaterialTheme.typography.titleSmall,
              fontWeight = FontWeight.ExtraBold,
              color = BurgundyInk,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              OutlinedTextField(
                value = chatTitle,
                onValueChange = { chatTitle = it },
                label = { Text("Chat") },
                singleLine = true,
                modifier = Modifier.weight(1f),
              )
              OutlinedTextField(
                value = sender,
                onValueChange = { sender = it },
                label = { Text("Sender") },
                singleLine = true,
                modifier = Modifier.weight(1f),
              )
            }
            OutlinedTextField(
              value = customText,
              onValueChange = { customText = it },
              label = { Text("Message text") },
              placeholder = { Text("e.g. review Monday ku shift aayiduchu") },
              modifier = Modifier.fillMaxWidth(),
            )
            Button(
              onClick = {
                if (customText.isNotBlank()) {
                  viewModel.injectDemoMessage(
                    chatTitle = chatTitle.ifBlank { "Project Team" },
                    sender = sender.ifBlank { "Friend" },
                    text = customText,
                  )
                  customText = ""
                }
              },
              colors = ButtonDefaults.buttonColors(containerColor = BurgundyInk, contentColor = ButterSurface),
              modifier = Modifier.fillMaxWidth(),
            ) {
              Text("Inject Through Pipeline", fontWeight = FontWeight.Bold)
            }
          }
        }
      }

      if (demoLog.isNotEmpty()) {
        item {
          Text(
            "Pipeline Output Log",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        items(demoLog) { entry ->
          Surface(
            color = ButterSurface,
            border = BorderStroke(1.5.dp, BurgundyInk),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth().stillOnNeoShadow(12.dp, 2.dp),
          ) {
            Column(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
              Text(
                entry.outcomeLabel,
                style = MaterialTheme.typography.labelMedium,
                color = BurgundyInk,
                fontWeight = FontWeight.ExtraBold,
              )
              Text(
                "[${entry.chatTitle}] ${entry.messageText}",
                style = MaterialTheme.typography.bodySmall,
                color = BurgundyInk.copy(alpha = 0.85f),
              )
            }
          }
        }
      }
    }
  }
}

@Composable
private fun ScenarioButton(title: String, subtitle: String, onClick: () -> Unit) {
  OutlinedButton(
    onClick = onClick,
    colors = ButtonDefaults.outlinedButtonColors(containerColor = ButterSurface, contentColor = BurgundyInk),
    border = BorderStroke(1.5.dp, BurgundyInk),
    shape = RoundedCornerShape(14.dp),
    modifier = Modifier.fillMaxWidth().stillOnNeoShadow(14.dp, 3.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = CoralAccent)
      Spacer(Modifier.width(10.dp))
      Column(modifier = Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, color = BurgundyInk)
        Text(
          subtitle,
          style = MaterialTheme.typography.labelSmall,
          color = BurgundyInk.copy(alpha = 0.78f),
        )
      }
    }
  }
}
