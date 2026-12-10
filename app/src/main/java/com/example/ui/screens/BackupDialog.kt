package com.example.ui.screens

import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.export.ExportHelper
import com.example.ui.export.sendExportEmail
import com.example.ui.theme.SophisticatedGold
import com.example.ui.theme.SophisticatedSage
import com.example.ui.theme.SophisticatedSurface
import com.example.ui.theme.SophisticatedSurfaceVariant
import com.example.ui.theme.SophisticatedTextMuted
import com.example.ui.theme.SophisticatedTextPrimary
import com.example.ui.viewmodel.NookViewModel
import kotlinx.coroutines.launch

@Composable
fun BackupDialog(
    viewModel: NookViewModel,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pendingExportJson by remember { mutableStateOf<String?>(null) }
    var isWorking by remember { mutableStateOf(false) }

    // File saver launcher for JSON export
    val createDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri: Uri? ->
        if (uri != null && pendingExportJson != null) {
            val saved = ExportHelper.saveJsonToUri(context, uri, pendingExportJson!!)
            if (saved) {
                viewModel.postUserMessage("Backup saved to device successfully!")
            } else {
                viewModel.postUserMessage("Failed to save backup file.")
            }
            pendingExportJson = null
            onDismiss()
        }
    }

    // Folder picker launcher for Backup All (creates nook_<date_time> subfolder with JSON + images)
    val backupFolderTreeLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri: Uri? ->
        if (treeUri != null) {
            isWorking = true
            viewModel.backupAllToFolder(context, treeUri) { result ->
                isWorking = false
                if (result.success) {
                    onDismiss()
                }
            }
        }
    }

    // Folder picker launcher for Restore Backup Folder
    val importFolderTreeLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri: Uri? ->
        if (treeUri != null) {
            isWorking = true
            viewModel.importBackupFolder(context, treeUri) {
                isWorking = false
                onDismiss()
            }
        }
    }

    // File picker launcher for single JSON import (supports legacy URL/base64 image conversion)
    val openDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            isWorking = true
            scope.launch {
                val jsonContent = ExportHelper.readJsonFromUri(context, uri)
                if (jsonContent != null) {
                    viewModel.importBackupJson(jsonContent, context) {
                        isWorking = false
                        onDismiss()
                    }
                } else {
                    isWorking = false
                    viewModel.postUserMessage("Unable to read selected file.")
                    onDismiss()
                }
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!isWorking) onDismiss() },
        containerColor = SophisticatedSurface,
        shape = RoundedCornerShape(24.dp),
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.CloudUpload,
                    contentDescription = null,
                    tint = SophisticatedGold,
                    modifier = Modifier.size(24.dp)
                )
                Text(
                    text = "Backup & Restore",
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
                    .verticalScroll(rememberScrollState())
                    .padding(top = 4.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Back up your entire library, book covers, note images, PDFs, star ratings, and markdown logs into a timestamped nook folder, or restore from previous backups.",
                    style = MaterialTheme.typography.bodySmall.copy(
                        color = SophisticatedTextMuted,
                        fontSize = 12.sp
                    )
                )

                if (isWorking) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(
                            color = SophisticatedGold,
                            strokeWidth = 2.5.dp,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = "Processing backup and images...",
                            style = MaterialTheme.typography.bodySmall.copy(color = SophisticatedGold)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(2.dp))

                // Option 1: One-Tap Backup All to Downloads/nook_<date_time> (API 29+)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    BackupOptionCard(
                        title = "Backup All to Downloads",
                        description = "Saves everything, images & PDFs into Downloads/nook_<date_time>",
                        icon = Icons.Outlined.FolderZip,
                        iconTint = SophisticatedGold,
                        testTag = "btn_backup_all_downloads",
                        enabled = !isWorking,
                        onClick = {
                            isWorking = true
                            viewModel.backupAllToDownloads(context) { result ->
                                isWorking = false
                                if (result.success) {
                                    onDismiss()
                                }
                            }
                        }
                    )
                }

                // Option 2: Backup All to Chosen Folder (creates nook_<date_time> inside chosen folder)
                BackupOptionCard(
                    title = "Backup All to Folder",
                    description = "Pick any folder to create a nook_<date_time> full backup",
                    icon = Icons.Outlined.CreateNewFolder,
                    iconTint = SophisticatedGold,
                    testTag = "btn_backup_all_folder",
                    enabled = !isWorking,
                    onClick = {
                        backupFolderTreeLauncher.launch(null)
                    }
                )

                // Option 3: Import Backup Folder (restores JSON + images + PDFs)
                BackupOptionCard(
                    title = "Restore Backup Folder",
                    description = "Select a nook_<date_time> folder to restore books, images & PDFs",
                    icon = Icons.Outlined.FolderOpen,
                    iconTint = SophisticatedSage,
                    testTag = "btn_import_backup_folder",
                    enabled = !isWorking,
                    onClick = {
                        importFolderTreeLauncher.launch(null)
                    }
                )

                // Option 4: Import JSON Backup (converts legacy image URLs/base64 into saved images)
                BackupOptionCard(
                    title = "Import JSON File",
                    description = "Restore from .json (converts old-style images to local files)",
                    icon = Icons.Outlined.FileUpload,
                    iconTint = SophisticatedSage,
                    testTag = "btn_import_json_file",
                    enabled = !isWorking,
                    onClick = {
                        openDocumentLauncher.launch(
                            arrayOf("application/json", "text/*", "*/*")
                        )
                    }
                )

                // Option 5: Export JSON File
                BackupOptionCard(
                    title = "Export JSON File",
                    description = "Save metadata & markdown notes (.json)",
                    icon = Icons.Outlined.FileDownload,
                    iconTint = SophisticatedTextMuted,
                    testTag = "btn_export_json_file",
                    enabled = !isWorking,
                    onClick = {
                        viewModel.prepareBackupJson { json ->
                            pendingExportJson = json
                            createDocumentLauncher.launch("nook_backup_${System.currentTimeMillis() / 1000}.json")
                        }
                    }
                )

                // Option 6: Share JSON File
                BackupOptionCard(
                    title = "Share JSON Backup",
                    description = "Send JSON file via email, cloud drive, or messaging",
                    icon = Icons.Outlined.Share,
                    iconTint = SophisticatedTextMuted,
                    testTag = "btn_share_json_file",
                    enabled = !isWorking,
                    onClick = {
                        viewModel.prepareBackupJson { json ->
                            ExportHelper.shareJsonFile(context, json)
                            onDismiss()
                        }
                    }
                )

                // Option 7: Email text summary
                BackupOptionCard(
                    title = "Email Text Summary",
                    description = "Send readable summary of your shelf and reading stats",
                    icon = Icons.Outlined.Email,
                    iconTint = SophisticatedTextMuted,
                    testTag = "btn_email_text_summary",
                    enabled = !isWorking,
                    onClick = {
                        viewModel.prepareExportData { text ->
                            context.sendExportEmail(
                                subject = "Nook Reading Log Export",
                                body = text
                            )
                            onDismiss()
                        }
                    }
                )
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !isWorking
            ) {
                Text("Close", color = SophisticatedTextMuted)
            }
        }
    )
}

@Composable
private fun BackupOptionCard(
    title: String,
    description: String,
    icon: ImageVector,
    iconTint: Color,
    testTag: String,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .testTag(testTag),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = SophisticatedSurfaceVariant),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.05f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.04f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(20.dp)
                )
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontWeight = FontWeight.SemiBold,
                        color = SophisticatedTextPrimary,
                        fontSize = 14.sp
                    )
                )
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall.copy(
                        color = SophisticatedTextMuted,
                        fontSize = 11.sp
                    ),
                    maxLines = 2
                )
            }
        }
    }
}
