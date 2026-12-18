package app.myown.notes.ui

import app.myown.core.android.util.tr
import app.myown.notes.R
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.myown.core.android.auth.describe
import app.myown.core.nextcloud.Permission
import app.myown.core.nextcloud.Share
import app.myown.core.nextcloud.ShareType
import app.myown.core.nextcloud.Sharee
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Partage d'une note avec un compte ou un groupe de l'installation, en lecture seule ou en
 * modification (API de partage de Nextcloud, la même que l'appli Fichiers).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShareSheet(vm: NotesViewModel, path: String, onDismiss: () -> Unit) {
    val repo = vm.repo
    val scope = rememberCoroutineScope()
    var shares by remember { mutableStateOf<List<Share>?>(null) }
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Sharee>>(emptyList()) }
    var editMode by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }

    suspend fun reload() { shares = runCatching { repo.shares(path) }.onFailure { error = describe(it) }.getOrDefault(emptyList()) }
    LaunchedEffect(path) { reload() }
    LaunchedEffect(query) {
        delay(300)
        results = runCatching { repo.searchSharees(query.trim()) }.getOrDefault(emptyList())
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 16.dp).navigationBarsPadding().imePadding()) {
            Text(tr(R.string.share), style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(12.dp))
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                SegmentedButton(editMode, { editMode = true }, SegmentedButtonDefaults.itemShape(0, 2)) { Text(tr(R.string.can_edit)) }
                SegmentedButton(!editMode, { editMode = false }, SegmentedButtonDefaults.itemShape(1, 2)) { Text(tr(R.string.read_only)) }
            }
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(query, { query = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                leadingIcon = { Icon(Icons.Outlined.Search, null) }, placeholder = { Text(tr(R.string.account_or_group_name)) })
            val already = shares.orEmpty().map { it.shareType to it.shareWith }.toSet()
            results.filter { (it.shareType to it.shareWith) !in already }.take(6).forEach { s ->
                Row(Modifier.fillMaxWidth().clickable {
                    scope.launch {
                        error = null
                        runCatching { repo.share(path, s, if (editMode) Permission.EDIT else Permission.READ_ONLY) }.onFailure { error = describe(it) }
                        query = ""; results = emptyList(); reload()
                    }
                }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Avatar(s.isGroup)
                    Spacer(Modifier.width(12.dp))
                    Text(s.label, Modifier.weight(1f))
                    Text(if (editMode) tr(R.string.add_edit) else tr(R.string.add_read), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                }
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp)) }
            HorizontalDivider(Modifier.padding(vertical = 12.dp))
            Text(tr(R.string.current_access), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            when {
                shares == null -> CircularProgressIndicator(Modifier.padding(16.dp).size(24.dp))
                shares!!.isEmpty() -> Text(tr(R.string.only_you_for_now), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 8.dp))
                else -> shares!!.filter { it.shareType == ShareType.USER || it.shareType == ShareType.GROUP }.forEach { s ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Avatar(s.shareType == ShareType.GROUP)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(s.shareWithDisplayName ?: s.shareWith ?: "?")
                            Text(if (s.canEdit) tr(R.string.can_edit) else tr(R.string.read_only), style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.clickable {
                                    scope.launch {
                                        runCatching { repo.updateShare(s.id, if (s.canEdit) Permission.READ_ONLY else Permission.EDIT) }.onFailure { error = describe(it) }
                                        reload()
                                    }
                                })
                        }
                        IconButton(onClick = { scope.launch { runCatching { repo.unshare(path, s.id) }.onFailure { error = describe(it) }; reload() } }) {
                            Icon(Icons.Outlined.Close, tr(R.string.remove_access))
                        }
                    }
                }
            }
            Text(tr(R.string.tap_can_edit_or_read_only_to_change_acce),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
        }
    }
}

@Composable
private fun Avatar(group: Boolean) {
    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.size(36.dp)) {
        Icon(if (group) Icons.Outlined.Group else Icons.Outlined.Person, null, Modifier.padding(8.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
    }
}
