package com.mss9ln.sky

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.CancellationException

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DraftPicker(
    loadDrafts: suspend () -> List<DraftSummary>,
    active: String,
    onDismiss: () -> Unit,
    onOpen: (String) -> Unit,
    onNew: () -> Unit,
) {
    val result by produceState<Result<List<DraftSummary>>?>(null, active) {
        value = try {
            Result.success(loadDrafts())
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Result.failure(error)
        }
    }
    val drafts = result?.getOrNull()
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Черновики", Modifier.padding(horizontal = 8.dp), style = MaterialTheme.typography.titleLarge)
            LazyColumn(
                Modifier.animateContentSize(animationSpec = skyTween<IntSize>(150)).heightIn(max = 300.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (drafts == null) {
                    item {
                        Box(Modifier.fillMaxWidth().heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
                            if (result?.isFailure == true) Text("Черновики недоступны")
                            else LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 10.dp))
                        }
                    }
                }
                items(drafts.orEmpty(), key = DraftSummary::id) { draft ->
                    val chosen = draft.id == active
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(14.dp))
                            .background(if (chosen) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                            .skyClickable(role = Role.Button, pressedScale = .98f) { onOpen(draft.id) }
                            .semantics { selected = chosen }.padding(horizontal = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(draft.title, Modifier.weight(1f))
                        Text("${draft.pageCount} стр.", style = MaterialTheme.typography.labelMedium)
                        if (chosen) Icon(Icons.Filled.Check, null, Modifier.size(19.dp))
                        else Spacer(Modifier.size(19.dp))
                    }
                }
            }
            HorizontalDivider()
            SkyTextButton(onClick = onNew, modifier = Modifier.heightIn(min = 48.dp)) {
                Icon(Icons.Filled.Add, null, Modifier.size(20.dp))
                Spacer(Modifier.size(6.dp))
                Text("Новый черновик")
            }
        }
    }
}
