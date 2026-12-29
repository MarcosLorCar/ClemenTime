package com.marcoslorcar.clementime.ui.screens.scheduleimport

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.marcoslorcar.clementime.R

@Composable
internal fun ImportSearchToggleButton(
    isSearchVisible: Boolean,
    onVisibleChange: (Boolean) -> Unit,
    onClearQuery: () -> Unit,
    @StringRes searchContentDescriptionRes: Int,
    modifier: Modifier = Modifier,
) {
    IconButton(
        onClick = {
            val nextVisible = !isSearchVisible
            onVisibleChange(nextVisible)
            if (!nextVisible) {
                onClearQuery()
            }
        },
        modifier = modifier,
    ) {
        Icon(
            imageVector = if (isSearchVisible) Icons.Default.Close else Icons.Default.Search,
            contentDescription =
                if (isSearchVisible) {
                    stringResource(R.string.content_description_close_search)
                } else {
                    stringResource(searchContentDescriptionRes)
                },
        )
    }
}

@Composable
internal fun ImportExpandableSearchBar(
    visible: Boolean,
    query: String,
    onQueryChange: (String) -> Unit,
    @StringRes placeholderRes: Int,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = fadeIn() + expandVertically(),
        exit = fadeOut() + shrinkVertically(),
    ) {
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            placeholder = { Text(stringResource(placeholderRes)) },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    IconButton(onClick = { onQueryChange("") }) {
                        Icon(
                            Icons.Default.Clear,
                            contentDescription = stringResource(R.string.content_description_clear_search),
                        )
                    }
                }
            },
            singleLine = true,
            shape = CircleShape,
        )
    }
}
