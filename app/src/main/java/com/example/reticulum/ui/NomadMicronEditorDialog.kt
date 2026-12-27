package com.example.reticulum.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Campaign
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.example.reticulum.ReticulumManager
import com.example.reticulum.protocol.MicronParser

private val MICRON_SNIPPETS = listOf(
    "> H1" to "\n> Heading\n",
    ">> H2" to "\n>> Section\n",
    "Bold" to "`!bold`!",
    "Italic" to "`*italic`*",
    "Underline" to "`_underlined`_",
    "Color" to "`F0cfaccent`f",
    "Link" to "[Open`local://welcome.mu]",
    "Input" to "\n<24|field`default>\n",
    "Check" to "\n<?|opt|*>Option\n",
    "Radio" to "\n<?|mode|fast>Fast\n",
    "Table" to "\n| Col A | Col B |\n| --- | --- |\n| 1 | 2 |\n",
    "Literal" to "\n`=\npreformatted\n`=\n",
    "Rule" to "\n-\n",
)

private val MICRON_TEMPLATES = listOf(
    "Home" to """
        > My Reticulum Node
        Welcome to my native Micron page!
        -
        >> About
        `!Zero HTML`!, zero JavaScript — pure mesh markup.
        -
        >> Quick Links
        [Browse Home`local://welcome.mu]
    """.trimIndent(),
    "Guestbook" to """
        > Node Guestbook
        Leave a signed note over LXMF or form POST.
        -
        <24|name`anonymous>
        <32|note`Hello mesh!>
        <?|notify|*>Ping me back
        [Submit Entry`local://guestbook.mu`name|note|notify]
    """.trimIndent(),
    "Status" to """
        > Node Status
        -
        | Service | State | Port / Aspect |
        | --- | --- | --- |
        | LXMF | `F0f0ONLINE`f | lxmf.delivery |
        | RRC | `F0f0ONLINE`f | rrc.hub |
        | NomadNet | `F0f0ONLINE`f | nomadnetwork.node |
    """.trimIndent(),
    "Files" to """
        > Shared Files
        List public files hosted by your external node daemon.
        -
        `=
        /file/readme.txt
        /file/schedule.mu
        `=
        [Download Readme`local://readme.txt]
    """.trimIndent(),
)

/**
 * Native Micron (`.mu`) page creator & editor for NomadNet nodes.
 * Zero HTML, zero JavaScript — previews strictly through [MicronParser].
 */
@Composable
fun NomadMicronEditorDialog(
    manager: ReticulumManager,
    initialTitle: String = "",
    initialPath: String = "local://my-node.mu",
    initialSource: String = DEFAULT_STUDIO_MU,
    onMessage: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var title by remember(initialTitle) { mutableStateOf(initialTitle) }
    var path by remember(initialPath) { mutableStateOf(initialPath) }
    var source by remember(initialSource) { mutableStateOf(initialSource) }
    var previewMode by remember { mutableStateOf(false) }
    var announceOnPublish by remember { mutableStateOf(true) }

    val primary = MaterialTheme.colorScheme.primary
    val secondary = MaterialTheme.colorScheme.secondary

    val exportMuLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(source) }
            onMessage("Exported .mu page")
        }.onFailure { onMessage("Export failed") }
    }
    val importMuLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            val raw = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (raw.isNotBlank()) {
                source = raw
                onMessage("Loaded .mu file (${raw.length} chars)")
            }
        }.onFailure { onMessage("Import failed") }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("Micron (.mu) Studio", modifier = Modifier.weight(1f))
                Row {
                    IconButton(onClick = { importMuLauncher.launch(arrayOf("text/*", "*/*")) }) {
                        Icon(Icons.Rounded.FileUpload, "Import .mu file", modifier = Modifier.size(20.dp))
                    }
                    IconButton(onClick = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText("Micron Source", source))
                        onMessage("Copied .mu source")
                    }) {
                        Icon(Icons.Rounded.ContentCopy, "Copy .mu source", modifier = Modifier.size(20.dp))
                    }
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 480.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Page / Node title") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("mu_editor_title"),
                )
                OutlinedTextField(
                    value = path,
                    onValueChange = { path = it },
                    label = { Text("Path (e.g. local://my-node.mu)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = !previewMode, onClick = { previewMode = false }, label = { Text("Edit") })
                        FilterChip(selected = previewMode, onClick = { previewMode = true }, label = { Text("Preview") })
                    }
                    Text("${source.length} chars", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }

                if (!previewMode) {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        MICRON_TEMPLATES.forEach { (tplLabel, tplBody) ->
                            FilterChip(
                                selected = false,
                                onClick = { source = tplBody; onMessage("Loaded $tplLabel template") },
                                label = { Text(tplLabel) },
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        MICRON_SNIPPETS.forEach { (label, snippet) ->
                            FilterChip(
                                selected = false,
                                onClick = { source += snippet },
                                label = { Text(label) },
                            )
                        }
                    }
                    OutlinedTextField(
                        value = source,
                        onValueChange = { source = it },
                        label = { Text("Micron (.mu) source") },
                        minLines = 8,
                        maxLines = 14,
                        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        modifier = Modifier.fillMaxWidth().testTag("mu_editor_source"),
                    )
                } else {
                    val nodes = remember(source) { MicronParser.parse(source) }
                    Surface(
                        color = Color(0xFF0A0A0D),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            nodes.forEach { node ->
                                when (node) {
                                    is MicronParser.Node.Divider -> HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                    is MicronParser.Node.Heading -> Text(
                                        text = buildPreviewAnnotated(node.spans, primary, secondary),
                                        fontWeight = FontWeight.Bold,
                                        color = primary,
                                        style = when (node.level) {
                                            1 -> MaterialTheme.typography.titleMedium
                                            2 -> MaterialTheme.typography.titleSmall
                                            else -> MaterialTheme.typography.bodyMedium
                                        },
                                    )
                                    is MicronParser.Node.Paragraph -> Text(
                                        text = buildPreviewAnnotated(node.spans, primary, secondary),
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                    is MicronParser.Node.LiteralBlock -> Text(node.text, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall, color = Color(0xFFD0E8EE))
                                    is MicronParser.Node.TableRow -> if (node.isHeaderDivider) {
                                        HorizontalDivider(color = primary.copy(alpha = 0.5f))
                                    } else {
                                        Text(node.cells.joinToString(" | "), style = MaterialTheme.typography.labelSmall, color = Color.White)
                                    }
                                    is MicronParser.Node.FormField -> Text("[Input: ${node.name} = \"${node.defaultValue}\"]", style = MaterialTheme.typography.labelSmall, color = secondary)
                                    is MicronParser.Node.Checkbox -> Text("[${if (node.checkedByDefault) "x" else " "}] ${node.label}", style = MaterialTheme.typography.labelSmall)
                                    is MicronParser.Node.RadioOption -> Text("(${if (node.selectedByDefault) "•" else " "}) ${node.label}", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("Announce nomadnetwork.node", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    Switch(checked = announceOnPublish, onCheckedChange = { announceOnPublish = it })
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = { exportMuLauncher.launch("${title.ifBlank { "page" }}.mu") },
                        modifier = Modifier.weight(1f).height(48.dp),
                    ) {
                        Icon(Icons.Rounded.FileDownload, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp)); Text("Export")
                    }
                    OutlinedButton(
                        onClick = {
                            manager.publishNomadLocalPage(title, path, source, announce = false)
                            onDismiss()
                        },
                        modifier = Modifier.weight(1f).height(48.dp),
                    ) {
                        Icon(Icons.Rounded.Save, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp)); Text("Save")
                    }
                }
                Button(
                    onClick = {
                        manager.publishNomadLocalPage(title, path, source, announce = announceOnPublish)
                        onDismiss()
                    },
                    modifier = Modifier.fillMaxWidth().height(48.dp).testTag("mu_editor_publish_button"),
                ) {
                    Icon(Icons.Rounded.Campaign, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp)); Text("Publish & Open")
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

private fun buildPreviewAnnotated(
    spans: List<MicronParser.Span>,
    linkColor: Color,
    defaultAccent: Color,
) = buildAnnotatedString {
    spans.forEach { sp ->
        val fg = MicronParser.micronHexToArgb(sp.fgHex)?.let { Color(it) } ?: if (sp.linkUrl != null) linkColor else Color.Unspecified
        val bg = MicronParser.micronHexToArgb(sp.bgHex)?.let { Color(it) } ?: Color.Unspecified
        withStyle(
            SpanStyle(
                color = fg,
                background = bg,
                fontWeight = if (sp.bold) FontWeight.Bold else null,
                fontStyle = if (sp.italic) FontStyle.Italic else null,
                textDecoration = if (sp.underline || sp.linkUrl != null) TextDecoration.Underline else null,
                fontFamily = if (sp.linkUrl != null) FontFamily.Monospace else null,
            ),
        ) {
            append(sp.text)
        }
        if (sp.linkUrl != null && sp.linkFields.isNotEmpty()) {
            withStyle(SpanStyle(color = defaultAccent, fontWeight = FontWeight.SemiBold)) {
                append(" [${sp.linkFields.joinToString(",")}]")
            }
        }
    }
}

private val DEFAULT_STUDIO_MU = MICRON_TEMPLATES.first().second
