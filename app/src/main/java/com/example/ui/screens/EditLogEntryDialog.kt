package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.data.local.ImageStorageHelper
import com.example.data.local.PdfStorageHelper
import com.example.data.model.LogEntry
import com.example.ui.components.FullScreenImageDialog
import com.example.ui.theme.SophisticatedBackground
import com.example.ui.theme.SophisticatedGold
import com.example.ui.theme.SophisticatedGoldContainer
import com.example.ui.theme.SophisticatedSage
import com.example.ui.theme.SophisticatedSageContainer
import com.example.ui.theme.SophisticatedSurface
import com.example.ui.theme.SophisticatedSurfaceVariant
import com.example.ui.theme.SophisticatedTerracotta
import com.example.ui.theme.SophisticatedTerracottaContainer
import com.example.ui.theme.SophisticatedTextMuted
import com.example.ui.theme.SophisticatedTextPrimary

@Composable
fun EditLogEntryDialog(
    entry: LogEntry,
    onDismiss: () -> Unit,
    onSave: (
        newContent: String,
        newType: String,
        newImagePaths: List<String>,
        newPdfPaths: List<String>
    ) -> Unit
) {
    val context = LocalContext.current
    var content by remember { mutableStateOf(entry.content) }
    var selectedType by remember { mutableStateOf(entry.type) }
    var imagePaths by remember { mutableStateOf(entry.imagePaths) }
    var newlyAddedPaths by remember { mutableStateOf(emptyList<String>()) }
    var pdfPaths by remember { mutableStateOf(entry.pdfPaths) }
    var newlyAddedPdfPaths by remember { mutableStateOf(emptyList<String>()) }
    var contentError by remember { mutableStateOf(false) }
    var showAttachMenu by remember { mutableStateOf(false) }
    var previewImagePath by remember { mutableStateOf<String?>(null) }

    val imagePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = 5)
    ) { uris: List<Uri> ->
        if (uris.isNotEmpty()) {
            val saved = uris.mapNotNull { uri ->
                ImageStorageHelper.saveUriToFolder(context, uri, isCover = false)
            }
            if (saved.isNotEmpty()) {
                imagePaths = imagePaths + saved
                newlyAddedPaths = newlyAddedPaths + saved
                contentError = false
            }
        }
    }

    val pdfPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris: List<Uri> ->
        if (uris.isNotEmpty()) {
            val saved = uris.mapNotNull { uri ->
                PdfStorageHelper.saveUriToFolder(context, uri)
            }
            if (saved.isNotEmpty()) {
                pdfPaths = pdfPaths + saved
                newlyAddedPdfPaths = newlyAddedPdfPaths + saved
                contentError = false
            }
        }
    }

    if (previewImagePath != null) {
        FullScreenImageDialog(
            imagePath = previewImagePath!!,
            onDismiss = { previewImagePath = null }
        )
    }

    val handleDismiss = {
        newlyAddedPaths.forEach { ImageStorageHelper.deleteImageIfOwned(context, it) }
        newlyAddedPdfPaths.forEach { PdfStorageHelper.deletePdfIfOwned(context, it) }
        onDismiss()
    }

    AlertDialog(
        onDismissRequest = handleDismiss,
        containerColor = SophisticatedSurface,
        shape = RoundedCornerShape(24.dp),
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.Edit,
                    contentDescription = null,
                    tint = SophisticatedGold,
                    modifier = Modifier.size(24.dp)
                )
                Text(
                    text = if (selectedType == LogEntry.TYPE_REVIEW) "Edit Review" else "Edit Note",
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontFamily = FontFamily.Serif,
                        fontWeight = FontWeight.SemiBold,
                        color = SophisticatedTextPrimary,
                        fontSize = 20.sp
                    )
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Type selector
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilterChip(
                        selected = selectedType == LogEntry.TYPE_NOTE,
                        onClick = { selectedType = LogEntry.TYPE_NOTE },
                        label = {
                            Text(
                                "Note",
                                fontSize = 12.sp,
                                color = if (selectedType == LogEntry.TYPE_NOTE) SophisticatedGold else SophisticatedTextMuted
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            containerColor = SophisticatedSurfaceVariant,
                            selectedContainerColor = SophisticatedGoldContainer
                        ),
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = selectedType == LogEntry.TYPE_NOTE,
                            borderColor = Color.Transparent,
                            selectedBorderColor = SophisticatedGold.copy(alpha = 0.5f)
                        ),
                        shape = RoundedCornerShape(12.dp)
                    )

                    FilterChip(
                        selected = selectedType == LogEntry.TYPE_REVIEW,
                        onClick = { selectedType = LogEntry.TYPE_REVIEW },
                        label = {
                            Text(
                                "Review",
                                fontSize = 12.sp,
                                color = if (selectedType == LogEntry.TYPE_REVIEW) SophisticatedSage else SophisticatedTextMuted
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            containerColor = SophisticatedSurfaceVariant,
                            selectedContainerColor = SophisticatedSageContainer
                        ),
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = selectedType == LogEntry.TYPE_REVIEW,
                            borderColor = Color.Transparent,
                            selectedBorderColor = SophisticatedSage.copy(alpha = 0.5f)
                        ),
                        shape = RoundedCornerShape(12.dp)
                    )
                }

                // Editable text
                OutlinedTextField(
                    value = content,
                    onValueChange = {
                        content = it
                        if (contentError && it.isNotBlank()) contentError = false
                    },
                    placeholder = {
                        Text(
                            "Write note or review (Markdown supported)...",
                            color = SophisticatedTextMuted,
                            fontSize = 14.sp
                        )
                    },
                    isError = contentError,
                    supportingText = if (contentError) {
                        { Text("Add text, an image, or a PDF", color = MaterialTheme.colorScheme.error) }
                    } else null,
                    minLines = 4,
                    maxLines = 10,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("input_edit_log_entry"),
                    shape = RoundedCornerShape(16.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = SophisticatedGold,
                        unfocusedBorderColor = Color.White.copy(alpha = 0.1f),
                        focusedContainerColor = SophisticatedBackground,
                        unfocusedContainerColor = SophisticatedBackground,
                        focusedTextColor = SophisticatedTextPrimary,
                        unfocusedTextColor = SophisticatedTextPrimary
                    )
                )

                // Attached Images & PDFs Section
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (imagePaths.isNotEmpty()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            imagePaths.forEach { path ->
                                Box(
                                    modifier = Modifier
                                        .size(72.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(12.dp))
                                        .clickable { previewImagePath = path }
                                ) {
                                    AsyncImage(
                                        model = ImageRequest.Builder(context)
                                            .data(path)
                                            .crossfade(true)
                                            .build(),
                                        contentDescription = "Attached note image",
                                        modifier = Modifier.fillMaxSize(),
                                        contentScale = ContentScale.Crop
                                    )
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(4.dp)
                                            .size(20.dp)
                                            .clip(CircleShape)
                                            .background(Color.Black.copy(alpha = 0.72f))
                                            .clickable {
                                                imagePaths = imagePaths - path
                                                if (newlyAddedPaths.contains(path)) {
                                                    ImageStorageHelper.deleteImageIfOwned(context, path)
                                                    newlyAddedPaths = newlyAddedPaths - path
                                                }
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = "Remove image",
                                            tint = Color.White,
                                            modifier = Modifier.size(12.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (pdfPaths.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            pdfPaths.forEach { path ->
                                Surface(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable { PdfStorageHelper.openPdf(context, path) },
                                    shape = RoundedCornerShape(12.dp),
                                    color = SophisticatedSurfaceVariant,
                                    border = BorderStroke(1.dp, SophisticatedTerracotta.copy(alpha = 0.35f))
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 10.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(28.dp)
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(SophisticatedTerracottaContainer),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = Icons.Outlined.PictureAsPdf,
                                                contentDescription = null,
                                                tint = SophisticatedTerracotta,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                        Text(
                                            text = PdfStorageHelper.getDisplayName(path),
                                            style = MaterialTheme.typography.bodySmall.copy(
                                                color = SophisticatedTextPrimary,
                                                fontWeight = FontWeight.Medium
                                            ),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Box(
                                            modifier = Modifier
                                                .size(22.dp)
                                                .clip(CircleShape)
                                                .background(Color.White.copy(alpha = 0.08f))
                                                .clickable {
                                                    pdfPaths = pdfPaths - path
                                                    if (newlyAddedPdfPaths.contains(path)) {
                                                        PdfStorageHelper.deletePdfIfOwned(context, path)
                                                        newlyAddedPdfPaths = newlyAddedPdfPaths - path
                                                    }
                                                },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Close,
                                                contentDescription = "Remove PDF",
                                                tint = SophisticatedTextPrimary,
                                                modifier = Modifier.size(13.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Box(modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = { showAttachMenu = true },
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, SophisticatedGold.copy(alpha = 0.45f)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = SophisticatedGold),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("btn_edit_entry_add_attachment")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.AttachFile,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Add Attachment", fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        }

                        DropdownMenu(
                            expanded = showAttachMenu,
                            onDismissRequest = { showAttachMenu = false },
                            containerColor = SophisticatedSurface,
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f))
                        ) {
                            DropdownMenuItem(
                                text = { Text("Image", color = SophisticatedTextPrimary) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Outlined.AddPhotoAlternate,
                                        contentDescription = null,
                                        tint = SophisticatedGold,
                                        modifier = Modifier.size(18.dp)
                                    )
                                },
                                onClick = {
                                    showAttachMenu = false
                                    imagePickerLauncher.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                    )
                                },
                                modifier = Modifier.testTag("menu_edit_attach_image")
                            )
                            DropdownMenuItem(
                                text = { Text("PDF File", color = SophisticatedTextPrimary) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Outlined.PictureAsPdf,
                                        contentDescription = null,
                                        tint = SophisticatedTerracotta,
                                        modifier = Modifier.size(18.dp)
                                    )
                                },
                                onClick = {
                                    showAttachMenu = false
                                    pdfPickerLauncher.launch(arrayOf("application/pdf"))
                                },
                                modifier = Modifier.testTag("menu_edit_attach_pdf")
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (content.isBlank() && imagePaths.isEmpty() && pdfPaths.isEmpty()) {
                        contentError = true
                    } else {
                        val removedOriginalImages = entry.imagePaths.filter { !imagePaths.contains(it) }
                        removedOriginalImages.forEach { ImageStorageHelper.deleteImageIfOwned(context, it) }
                        val removedOriginalPdfs = entry.pdfPaths.filter { !pdfPaths.contains(it) }
                        removedOriginalPdfs.forEach { PdfStorageHelper.deletePdfIfOwned(context, it) }
                        onSave(content.trim(), selectedType, imagePaths, pdfPaths)
                    }
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = SophisticatedGold,
                    contentColor = SophisticatedBackground
                ),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.testTag("btn_save_edit_entry")
            ) {
                Text("Save Changes", fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(
                onClick = handleDismiss,
                colors = ButtonDefaults.textButtonColors(contentColor = SophisticatedTextMuted)
            ) {
                Text("Cancel")
            }
        }
    )
}
