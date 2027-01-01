package com.refind.app.ui

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage

private val DEFAULT_SPOT_PRESETS = listOf(
    "Wardrobe",
    "Desk Drawer",
    "Backpack",
    "Bookshelf",
    "Bedside Table",
    "Kitchen",
    "Car"
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SpotCaptureSheet(
    previewUri: Uri,
    savedSpots: List<String>,
    onPickFromGallery: () -> Unit,
    onDismiss: () -> Unit,
    onSave: (itemName: String, locationSpot: String, note: String) -> Unit
) {
    var locationSpot by remember(previewUri) { mutableStateOf("") }
    var itemName by remember(previewUri) { mutableStateOf("") }
    var note by remember(previewUri) { mutableStateOf("") }

    val quickSuggestions = remember(savedSpots) {
        (savedSpots + DEFAULT_SPOT_PRESETS).distinctBy { it.lowercase() }.take(10)
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp)
                .padding(bottom = 26.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Save Physical Spot",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Saved locally — auto-tagged by offline vision so you can search by thing or place.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                TextButton(onClick = onPickFromGallery) {
                    Text("Pick Photo")
                }
            }

            AsyncImage(
                model = previewUri,
                contentDescription = "Captured item preview",
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 140.dp, max = 210.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
            )

            OutlinedTextField(
                value = locationSpot,
                onValueChange = { locationSpot = it.take(120) },
                label = { Text("Where did you keep it? *") },
                placeholder = { Text("e.g., Top shelf of wooden wardrobe") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Text(
                text = "Quick rooms & spots",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                quickSuggestions.forEach { suggestion ->
                    FilterChip(
                        selected = locationSpot.equals(suggestion, ignoreCase = true),
                        onClick = { locationSpot = suggestion },
                        label = { Text(suggestion, style = MaterialTheme.typography.labelSmall) }
                    )
                }
            }

            OutlinedTextField(
                value = itemName,
                onValueChange = { itemName = it.take(80) },
                label = { Text("Item name (optional)") },
                placeholder = { Text("Leave blank to auto-detect (e.g., Charger, Watch)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            OutlinedTextField(
                value = note,
                onValueChange = { note = it.take(280) },
                label = { Text("Extra note (optional)") },
                placeholder = { Text("e.g., Spare key for hostel locker") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(4.dp))

            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f)) {
                    Text("Cancel")
                }
                Button(
                    onClick = { onSave(itemName, locationSpot, note) },
                    enabled = locationSpot.isNotBlank(),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Save Spot")
                }
            }
        }
    }
}
