package de.hamzabistro.printstation.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Badge as CountBadge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.DrawerState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import de.hamzabistro.printstation.R
import de.hamzabistro.printstation.core.AppRelease
import de.hamzabistro.printstation.core.InstallState
import de.hamzabistro.printstation.core.IssuesState
import de.hamzabistro.printstation.core.TillState
import kotlinx.coroutines.launch

/**
 * Who and what the drawer's header names: the account signed in, this
 * device, the build — and a newer build when there is one (android#40),
 * rather than a line above the queue, with how far fetching it is.
 */
data class DrawerHeader(
    val account: String?,
    val device: String,
    val version: String,
    val update: AppRelease? = null,
    val install: InstallState = InstallState.Idle,
)

/**
 * The way from every screen to every other, in a drawer from the left: opened
 * with ☰ or a swipe, closed with back, a tap beside it or a choice, the
 * screen shown marked in it ([current]).
 * The same modal drawer on a tablet as on a phone: the queue's three columns
 * keep the whole width, and the screens behind it are rarely needed while
 * orders come in. In three sections, the same for every account (#114). "Kasse" only on a database that has a till, with the
 * sales left open on it; "Reklamationen" only on a database that has them, with
 * the number open on it — and on ☰ too ([MenuButton]).
 */
@Composable
fun StaffDrawer(
    drawer: DrawerState,
    current: StaffScreen,
    issues: IssuesState,
    header: DrawerHeader,
    onOpen: (StaffScreen) -> Unit,
    onInstall: (AppRelease) -> Unit = {},
    till: TillState = TillState(),
    content: @Composable () -> Unit,
) {
    val scope = rememberCoroutineScope()
    ModalNavigationDrawer(
        drawerState = drawer,
        drawerContent = {
            ModalDrawerSheet {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 12.dp)) {
                    Header(header, onInstall)
                    HorizontalDivider(Modifier.padding(horizontal = 28.dp, vertical = 8.dp))
                    for ((index, section) in drawerSections(issues, till).withIndex()) {
                        if (index > 0) HorizontalDivider(Modifier.padding(horizontal = 28.dp, vertical = 8.dp))
                        Text(
                            stringResource(section.label),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 28.dp, vertical = 8.dp),
                        )
                        for (entry in section.entries) {
                            val count =
                                when (entry.screen) {
                                    StaffScreen.ISSUES -> issues.count
                                    StaffScreen.TILL -> till.open.size
                                    else -> 0
                                }
                            NavigationDrawerItem(
                                icon = { Icon(painterResource(entry.icon), contentDescription = null) },
                                label = { Text(stringResource(entry.label)) },
                                badge = { if (count > 0) CountBadge { Text(count.toString()) } },
                                selected = entry.screen == current,
                                onClick = {
                                    scope.launch { drawer.close() }
                                    onOpen(entry.screen)
                                },
                                modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding),
                            )
                        }
                    }
                }
            }
        },
        content = content,
    )
    // A keyboard up for the screen below would cover half of it.
    val focused = LocalFocusManager.current
    LaunchedEffect(drawer.isOpen) { if (drawer.isOpen) focused.clearFocus() }
    // Only once it is open: after the screen's own, so back closes the drawer first.
    if (drawer.isOpen) BackHandler { scope.launch { drawer.close() } }
}

/**
 * ☰, with the number of open Reklamationen on its corner while there are
 * any, else a dot while an update waits in the drawer's header.
 */
@Composable
fun MenuButton(open: Int, update: Boolean = false, onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        val label = stringResource(if (update) R.string.menu_open_update else R.string.menu_open)
        val icon = @Composable { Icon(painterResource(R.drawable.ic_menu), contentDescription = label) }
        when {
            open > 0 -> BadgedBox(badge = { CountBadge { Text(open.toString()) } }) { icon() }
            update -> BadgedBox(badge = { CountBadge() }) { icon() }
            else -> icon()
        }
    }
}

@Composable
private fun Header(header: DrawerHeader, onInstall: (AppRelease) -> Unit) {
    Column(Modifier.padding(horizontal = 28.dp, vertical = 8.dp)) {
        Text(stringResource(R.string.drawer_shop), style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(4.dp))
        header.account?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        val muted = MaterialTheme.colorScheme.onSurfaceVariant
        Text(stringResource(R.string.drawer_device, header.device), style = MaterialTheme.typography.bodySmall, color = muted)
        Text(stringResource(R.string.app_version, header.version), style = MaterialTheme.typography.bodySmall, color = muted)
        header.update?.let { release ->
            Spacer(Modifier.height(8.dp))
            Text(stringResource(R.string.update_available, release.versionName), style = MaterialTheme.typography.titleSmall)
            InstallButton(release, header.install, onInstall, Modifier.padding(top = 4.dp))
            if (header.install is InstallState.Failed) InstallFailed(release)
        }
    }
}

private class DrawerEntry(val screen: StaffScreen, @StringRes val label: Int, @DrawableRes val icon: Int)

private class DrawerSection(@StringRes val label: Int, val entries: List<DrawerEntry>)

/**
 * Three sections, each in the order of how often it is opened (#114):
 * what the rush needs (Speisekarte too, for what is sold out), the money at
 * the end of the day, and what is set or fetched once in a while.
 */
private fun drawerSections(issues: IssuesState, till: TillState): List<DrawerSection> =
    listOf(
        DrawerSection(
            R.string.drawer_section_daily,
            listOfNotNull(
                DrawerEntry(StaffScreen.QUEUE, R.string.queue_title, R.drawable.ic_orders),
                // Only on a database that has a till.
                DrawerEntry(StaffScreen.TILL, R.string.till_title, R.drawable.ic_till).takeIf { till.available == true },
                DrawerEntry(StaffScreen.HISTORY, R.string.history_title, R.drawable.ic_history),
                DrawerEntry(StaffScreen.ISSUES, R.string.issues_title, R.drawable.ic_issues).takeIf { issues.available == true },
                DrawerEntry(StaffScreen.MENU, R.string.menu_title, R.drawable.ic_menu_card),
            ),
        ),
        DrawerSection(
            R.string.drawer_section_money,
            listOfNotNull(
                // The Kassensturz is a section of it.
                DrawerEntry(StaffScreen.KASSENBUCH, R.string.kb_title, R.drawable.ic_cash_book),
                // Only on a database that has a till: what it enters are counter sales.
                DrawerEntry(StaffScreen.KASSENAUSFALL, R.string.ka_title, R.drawable.ic_outage).takeIf { till.available == true },
            ),
        ),
        DrawerSection(
            R.string.drawer_section_admin,
            listOf(
                DrawerEntry(StaffScreen.REPORT, R.string.report_title, R.drawable.ic_report),
                DrawerEntry(StaffScreen.NACHSCHAU, R.string.nachschau_title, R.drawable.ic_archive),
                DrawerEntry(StaffScreen.HOURS, R.string.hours_title, R.drawable.ic_hours),
                DrawerEntry(StaffScreen.SETTINGS, R.string.settings, R.drawable.ic_settings),
            ),
        ),
    )
