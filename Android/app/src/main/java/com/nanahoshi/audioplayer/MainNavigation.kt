package com.nanahoshi.audioplayer

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.automirrored.outlined.QueueMusic
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController

internal data class MainNavigationItem(
    val graph: String,
    val rootRoute: String,
    @StringRes val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
) {
    fun isSelected(activeGraph: String): Boolean = activeGraph == graph

    fun navigate(navController: NavController) {
        navController.navigateTab(graph, rootRoute)
    }
}

internal val mainNavigationItems = listOf(
    MainNavigationItem(
        graph = TabGraphs.Library,
        rootRoute = Routes.Library,
        labelRes = R.string.nav_library,
        selectedIcon = Icons.Filled.LibraryMusic,
        unselectedIcon = Icons.Outlined.LibraryMusic,
    ),
    MainNavigationItem(
        graph = TabGraphs.Playlists,
        rootRoute = Routes.Playlists,
        labelRes = R.string.nav_playlists,
        selectedIcon = Icons.AutoMirrored.Filled.QueueMusic,
        unselectedIcon = Icons.AutoMirrored.Outlined.QueueMusic,
    ),
    MainNavigationItem(
        graph = TabGraphs.Online,
        rootRoute = Routes.Online,
        labelRes = R.string.nav_online,
        selectedIcon = Icons.Filled.Search,
        unselectedIcon = Icons.Outlined.Search,
    ),
    MainNavigationItem(
        graph = TabGraphs.Mine,
        rootRoute = Routes.Mine,
        labelRes = R.string.nav_mine,
        selectedIcon = Icons.Filled.Person,
        unselectedIcon = Icons.Outlined.Person,
    ),
)

@Composable
internal fun MainNavigationBar(
    activeGraph: String,
    onNavigate: (MainNavigationItem) -> Unit,
) {
    NavigationBar {
        MainNavigationItems(activeGraph) { item, selected ->
            NavigationBarItem(
                selected = selected,
                onClick = { onNavigate(item) },
                icon = { MainNavigationIcon(item, selected) },
                label = { MainNavigationLabel(item.labelRes) },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MainNavigationRail(
    activeGraph: String,
    onNavigate: (MainNavigationItem) -> Unit,
) {
    NavigationRail(
        modifier = Modifier.fillMaxHeight(),
        windowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical),
    ) {
        MainNavigationItems(activeGraph) { item, selected ->
            NavigationRailItem(
                selected = selected,
                onClick = { onNavigate(item) },
                icon = { MainNavigationIcon(item, selected) },
                label = { MainNavigationLabel(item.labelRes) },
            )
        }
    }
}

@Composable
private fun MainNavigationItems(
    activeGraph: String,
    itemContent: @Composable (MainNavigationItem, Boolean) -> Unit,
) {
    mainNavigationItems.forEach { item ->
        itemContent(item, item.isSelected(activeGraph))
    }
}

@Composable
private fun MainNavigationIcon(item: MainNavigationItem, selected: Boolean) {
    Icon(
        if (selected) item.selectedIcon else item.unselectedIcon,
        contentDescription = null,
    )
}

@Composable
private fun MainNavigationLabel(@StringRes labelRes: Int) {
    Text(
        stringResource(labelRes),
        // Fit the label to its slot without shrinking the navigation item's touch target.
        autoSize = TextAutoSize.StepBased(
            minFontSize = 8.sp,
            maxFontSize = MaterialTheme.typography.labelMedium.fontSize,
            stepSize = 0.5.sp,
        ),
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis,
    )
}
