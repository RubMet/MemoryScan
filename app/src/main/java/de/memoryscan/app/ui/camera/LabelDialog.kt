package de.memoryscan.app.ui.camera

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import de.memoryscan.app.data.PhotoLabel
import java.time.LocalDate

/** Album und Aufnahmezeit für alle folgenden Scans. */
@Composable
fun LabelDialog(current: PhotoLabel, onSave: (PhotoLabel) -> Unit, onDismiss: () -> Unit) {
    var album by rememberSaveable { mutableStateOf(current.album.orEmpty()) }
    var year by rememberSaveable { mutableStateOf(current.year?.toString().orEmpty()) }
    var month by rememberSaveable { mutableStateOf(current.month) }
    val yearValid = year.isEmpty() || year.toIntOrNull()?.let { PhotoLabel.isValidYear(it) } == true

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Album und Jahr") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
                Text("Gilt für alle folgenden Scans, bis du es änderst. Alle Angaben sind freiwillig.")
                OutlinedTextField(
                    value = album, onValueChange = { album = it }, label = { Text("Album") }, singleLine = true,
                    placeholder = { Text("z. B. Kreta") },
                    keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = year, onValueChange = { new -> year = new.filter(Char::isDigit).take(4) },
                        label = { Text("Jahr") }, singleLine = true, isError = !yearValid,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                        modifier = Modifier.weight(1f),
                    )
                    MonthPicker(month, enabled = year.isNotEmpty(), Modifier.weight(1f)) { month = it }
                }
                if (!yearValid) {
                    Text(
                        "Bitte ein Jahr von ${PhotoLabel.FIRST_YEAR} bis ${LocalDate.now().year} eingeben.",
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (!current.isEmpty) TextButton(onClick = { onSave(PhotoLabel()) }) { Text("Angaben entfernen") }
            }
        },
        confirmButton = {
            TextButton(
                enabled = yearValid,
                onClick = {
                    val y = year.toIntOrNull()
                    onSave(PhotoLabel(PhotoLabel.cleanAlbum(album), y, month.takeIf { y != null }))
                },
            ) { Text("Übernehmen") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Abbrechen") } },
    )
}

@Composable
private fun MonthPicker(month: Int?, enabled: Boolean, modifier: Modifier, onSelect: (Int?) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    Box(modifier) {
        OutlinedButton(onClick = { open = true }, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
            Text(month?.let(PhotoLabel::monthName) ?: "Monat", maxLines = 1)
        }
        DropdownMenu(open, onDismissRequest = { open = false }) {
            (listOf<Int?>(null) + (1..12)).forEach { option ->
                DropdownMenuItem(
                    text = { Text(option?.let(PhotoLabel::monthName) ?: "Unbekannt") },
                    onClick = {
                        open = false
                        onSelect(option)
                    },
                )
            }
        }
    }
}
