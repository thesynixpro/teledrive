package com.aprax.teledrive.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aprax.teledrive.ui.theme.DriveColors
import com.aprax.teledrive.ui.theme.extended
import java.util.Locale
import java.util.concurrent.TimeUnit

/** Formats bytes as "1.4 GB" style text. Real values only — nothing is faked. */
fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val units = listOf("B", "KB", "MB", "GB", "TB")
    var value = bytes.toDouble()
    var index = 0
    while (value >= 1024 && index < units.lastIndex) {
        value /= 1024
        index++
    }
    return if (index == 0) "${bytes} ${units[0]}" else String.format(Locale.US, "%.1f %s", value, units[index])
}

/** Formats a transfer speed from bytes/elapsed-time, returns "—" when unknown. */
fun formatSpeed(bytes: Long, elapsedMs: Long): String {
    if (bytes <= 0 || elapsedMs <= 0) return "—"
    return formatBytes(bytes * 1000 / elapsedMs) + "/s"
}

fun formatRelative(timestamp: Long): String {
    val delta = System.currentTimeMillis() - timestamp
    val minutes = TimeUnit.MILLISECONDS.toMinutes(delta)
    return when {
        minutes < 1 -> "just now"
        minutes < 60 -> "$minutes min ago"
        minutes < 1440 -> "${TimeUnit.MINUTES.toHours(minutes)} h ago"
        else -> "${TimeUnit.MINUTES.toDays(minutes)} d ago"
    }
}

@Composable
fun ScreenHeader(title: String, subtitle: String) {
    Column {
        Text(title, fontSize = 26.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onBackground)
        Spacer(Modifier.height(4.dp))
        Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier = modifier,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onBackground
    )
}

/** Card with the app's subtle border + soft elevation, used across every screen. */
@Composable
fun AppCard(
    modifier: Modifier = Modifier,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.extended.cardBorder)
    ) { Column(Modifier.padding(18.dp), content = content) }
}

@Composable
fun StatCard(title: String, value: String, icon: ImageVector, modifier: Modifier = Modifier) {
    AppCard(modifier) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
        Spacer(Modifier.height(10.dp))
        Text(value, fontSize = 22.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(title, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun EmptyState(title: String, description: String, icon: ImageVector) {
    AppCard {
        Column(
            Modifier.fillMaxWidth().padding(vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(32.dp))
            Spacer(Modifier.height(10.dp))
            Text(title, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(2.dp))
            Text(
                description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/** Small status pill: green only when the state genuinely reports success. */
@Composable
fun StatusPill(text: String, positive: Boolean) {
    val bg = if (positive) MaterialTheme.extended.successContainer else MaterialTheme.extended.warningContainer
    val fg = if (positive) MaterialTheme.extended.onSuccessContainer else MaterialTheme.extended.onWarningContainer
    Row(
        modifier = Modifier
            .background(bg, RoundedCornerShape(50))
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text, style = MaterialTheme.typography.labelMedium, color = fg, fontWeight = FontWeight.Medium)
    }
}

@Composable
fun InfoRow(label: String, value: String, trailing: (@Composable () -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
        Spacer(Modifier.width(12.dp))
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1.2f, fill = false)
        )
        if (trailing != null) {
            Spacer(Modifier.width(8.dp))
            trailing()
        }
    }
}

/** Which Drive-style tint and glyph a file gets, chosen from its name/MIME type. */
enum class FileKind(val label: String) {
    Folder("Folder"),
    Image("Image"),
    Video("Video"),
    Audio("Audio"),
    Pdf("PDF"),
    Document("Document"),
    Spreadsheet("Spreadsheet"),
    Presentation("Presentation"),
    Archive("Archive"),
    Code("Code"),
    Text("Text"),
    Generic("File");

    val tint: Color
        @Composable get() = when (this) {
            Folder -> DriveColors.Folder
            Image -> DriveColors.Image
            Video -> DriveColors.Video
            Audio -> DriveColors.Audio
            Pdf -> DriveColors.Pdf
            Document -> DriveColors.Docs
            Spreadsheet -> DriveColors.Sheets
            Presentation -> DriveColors.Slides
            Archive -> DriveColors.Archive
            Code -> DriveColors.Code
            Text -> DriveColors.Text
            Generic -> DriveColors.Generic
        }

    val glyph: ImageVector
        get() = when (this) {
            Folder -> Icons.Default.Folder
            Image -> Icons.Default.Image
            Video -> Icons.Default.Movie
            Audio -> Icons.Default.Audiotrack
            Pdf, Document, Text, Spreadsheet, Presentation -> Icons.Default.Description
            Archive -> Icons.Default.FolderZip
            Code -> Icons.Default.Code
            Generic -> Icons.Default.InsertDriveFile
        }
}

/** Picks a [FileKind] from the stored MIME type, falling back to the extension. */
fun fileKindOf(name: String, mimeType: String): FileKind {
    val mime = mimeType.lowercase()
    when {
        mime.startsWith("image/") -> return FileKind.Image
        mime.startsWith("video/") -> return FileKind.Video
        mime.startsWith("audio/") -> return FileKind.Audio
        mime == "application/pdf" -> return FileKind.Pdf
        mime.contains("spreadsheet") || mime.contains("excel") -> return FileKind.Spreadsheet
        mime.contains("presentation") || mime.contains("powerpoint") -> return FileKind.Presentation
        mime.contains("zip") || mime.contains("tar") || mime.contains("compressed") -> return FileKind.Archive
        mime.startsWith("text/") -> return FileKind.Text
    }
    return when (name.substringAfterLast('.', "").lowercase()) {
        "png", "jpg", "jpeg", "gif", "webp", "bmp", "heic", "svg" -> FileKind.Image
        "mp4", "mkv", "mov", "webm", "avi", "3gp" -> FileKind.Video
        "mp3", "wav", "ogg", "m4a", "flac", "aac" -> FileKind.Audio
        "pdf" -> FileKind.Pdf
        "doc", "docx", "odt", "rtf" -> FileKind.Document
        "xls", "xlsx", "csv", "ods" -> FileKind.Spreadsheet
        "ppt", "pptx", "odp" -> FileKind.Presentation
        "zip", "rar", "7z", "tar", "gz", "xz", "jar", "apk" -> FileKind.Archive
        "kt", "java", "js", "ts", "py", "c", "cpp", "h", "json", "xml", "html", "css", "sh", "gradle" -> FileKind.Code
        "txt", "md", "log" -> FileKind.Text
        else -> FileKind.Generic
    }
}

/**
 * Circular, colour-washed file avatar, the Drive list's most recognisable element.
 */
@Composable
fun FileAvatar(kind: FileKind, size: Dp = 40.dp, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(size)
            .background(kind.tint.copy(alpha = 0.12f), CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            kind.glyph,
            contentDescription = kind.label,
            tint = kind.tint,
            modifier = Modifier.size(size * 0.5f)
        )
    }
}

/**
 * Drive-style list row: avatar, two-line label, optional trailing content.
 *
 * Rows are separated by a hairline inset to the text column, exactly like Drive,
 * instead of being boxed in individual cards.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DriveListRow(
    kind: FileKind,
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    selected: Boolean = false,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .then(
                when {
                    onClick != null || onLongClick != null -> Modifier.combinedClickable(
                        onClick = { onClick?.invoke() },
                        onLongClick = onLongClick
                    )
                    else -> Modifier
                }
            )
            .background(if (selected) MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f) else Color.Transparent)
            .padding(horizontal = 4.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (leading != null) {
            leading()
            Spacer(Modifier.width(12.dp))
        }
        FileAvatar(kind)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(2.dp))
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (trailing != null) {
            Spacer(Modifier.width(8.dp))
            trailing()
        }
    }
}

/** Rounded search field, matching Drive's pill-shaped search bar. */
@Composable
fun DriveSearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier
) {
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = modifier.fillMaxWidth(),
        placeholder = { Text(placeholder) },
        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
        trailingIcon = {
            if (query.isNotEmpty()) {
                IconButton(onClick = { onQueryChange("") }) {
                    Icon(Icons.Default.Close, contentDescription = "Clear search")
                }
            }
        },
        singleLine = true,
        shape = RoundedCornerShape(28.dp),
        colors = OutlinedTextFieldDefaults.colors(
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
            focusedContainerColor = MaterialTheme.colorScheme.surface,
            unfocusedBorderColor = Color.Transparent,
            focusedBorderColor = MaterialTheme.colorScheme.primary
        )
    )
}

/** Filter chip used for Drive's All / Images / Videos style tabs. */
@Composable
fun DriveFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label) },
        modifier = modifier,
        shape = RoundedCornerShape(10.dp)
    )
}

/** Section header with the small trailing action Drive puts on the right. */
@Composable
fun DriveSectionHeader(title: String, modifier: Modifier = Modifier) {
    Text(
        title,
        modifier = modifier.padding(vertical = 8.dp),
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

/**
 * Round selection marker shown in front of a row while multi-select is active.
 *
 * A filled circle with a tick replaces the file avatar, which is how Drive marks
 * a picked item; the unchecked state is a thin ring so the row still reads as a
 * list rather than a form.
 */
@Composable
fun SelectionMark(selected: Boolean) {
    Box(
        modifier = Modifier
            .size(24.dp)
            .then(
                if (selected) Modifier.background(MaterialTheme.colorScheme.primary, CircleShape)
                else Modifier.border(2.dp, MaterialTheme.extended.cardBorder, CircleShape)
            ),
        contentAlignment = Alignment.Center
    ) {
        if (selected) {
            Icon(
                Icons.Default.CheckCircle,
                contentDescription = "Selected",
                tint = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}
