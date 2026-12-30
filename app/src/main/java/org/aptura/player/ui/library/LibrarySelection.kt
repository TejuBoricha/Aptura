package org.aptura.player.ui.library

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue

/** The videos picked in the library, and the ones cut or copied to be pasted into another folder. */
@Stable
internal class LibrarySelection(
    selected: MutableState<Set<String>>,
    clipboard: MutableState<List<String>>,
    isCut: MutableState<Boolean>
) {
    var selectedUris by selected
    var clipboardUris by clipboard
        private set
    var clipboardIsCut by isCut
        private set

    fun clear() {
        selectedUris = emptySet()
    }

    fun toggle(uri: String) {
        selectedUris = if (uri in selectedUris) selectedUris - uri else selectedUris + uri
    }

    fun select(uri: String) {
        selectedUris = selectedUris + uri
    }

    fun putOnClipboard(uris: List<String>, isCut: Boolean) {
        clipboardUris = uris
        clipboardIsCut = isCut
    }

    fun clearClipboard() = putOnClipboard(emptyList(), isCut = false)

    /** These files are gone from where they were, so they can't be pasted any more. */
    fun forget(uris: Collection<String>) {
        clipboardUris = clipboardUris - uris.toSet()
        if (clipboardUris.isEmpty()) clipboardIsCut = false
    }

    /** The library stays usable during a transfer, so a selection made meanwhile, of other videos, is kept. */
    fun clearIfAnyOf(uris: Collection<String>) {
        if (selectedUris.any { it in uris }) clear()
    }
}

/** Survives a recreated screen, and lets go of selected videos that are no longer listed. */
@Composable
internal fun rememberLibrarySelection(videos: List<VideoCardUiModel>): LibrarySelection {
    val selected = rememberSaveable { mutableStateOf(emptySet<String>()) }
    val clipboard = rememberSaveable { mutableStateOf(emptyList<String>()) }
    val isCut = rememberSaveable { mutableStateOf(false) }
    val selection = remember { LibrarySelection(selected, clipboard, isCut) }
    LaunchedEffect(videos) {
        val visible = videos.mapTo(mutableSetOf()) { it.uri }
        selection.selectedUris = selection.selectedUris.filterTo(mutableSetOf(), visible::contains)
    }
    return selection
}
