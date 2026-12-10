package com.westly.neribogroup.feature.group

import com.westly.neribogroup.feature.common.rememberKept
import com.westly.neribogroup.feature.common.rememberKeptListState
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.westly.neribogroup.Section
import com.westly.neribogroup.data.CaseEngine
import com.westly.neribogroup.data.DEFAULT_COMPANY_NAME
import com.westly.neribogroup.data.HOSTING_APP_ID
import com.westly.neribogroup.data.HostingEngine
import com.westly.neribogroup.data.Ledger
import com.westly.neribogroup.data.SocialsRules
import com.westly.neribogroup.data.StorageRules
import com.westly.neribogroup.feature.cloud.CloudDot
import com.westly.neribogroup.feature.cloud.CloudStatusDot
import com.westly.neribogroup.feature.common.ConfirmDialog
import com.westly.neribogroup.feature.common.TopSaveActions
import com.westly.neribogroup.feature.common.SearchField
import com.westly.neribogroup.feature.common.SectionTitle
import com.westly.neribogroup.feature.common.matchesQuery
import com.westly.neribogroup.feature.common.profitColor
import com.westly.neribogroup.feature.common.rememberNowMillis
import com.westly.neribogroup.ui.formatCount
import com.westly.neribogroup.ui.formatDate
import com.westly.neribogroup.ui.formatNaira
import com.westly.neribogroup.ui.formatUsd

/**
 * The home page. It stays short however many apps there are: search, the money summary,
 * a renewals alert, a red alert when a legal payment is due, and six tiles (Apps, Renewals, Staff,
 * Company costs, Google Play Balance, Customer Service & Complaints) that open their own pages.
 * The three-dot menu has Edit, Settings, Export backup and Import backup.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GroupDashboardScreen(
    ledger: Ledger,
    onOpenSection: (Section) -> Unit,
    onOpenApp: (String) -> Unit,
    onOpenStaff: (String) -> Unit,
    onOpenLegal: () -> Unit,
    onOpenCase: (String) -> Unit,
    onClock: (Long) -> Unit,
    onOpenSettings: () -> Unit,
    /** The tiny cloud status dot over the three-dot button. Grey when the cloud is not connected. */
    cloudDot: CloudDot = CloudDot.GREY,
    onSave: (Ledger) -> Unit,
    onExport: () -> Unit,
    onImport: () -> Unit,
    /** Opens the CEO office (the Dell). Null inside the Dell itself, so the tile is not shown there. */
    onOpenDell: (() -> Unit)? = null
) {
    var editing by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf(ledger) }
    var menuOpen by remember { mutableStateOf(false) }
    var confirmImport by remember { mutableStateOf(false) }
    var query by rememberKept("query", "")

    val now = rememberNowMillis()
    LaunchedEffect(now) { onClock(now) }
    val effectiveNow = maxOf(now, ledger.casesClockMillis)
    val shown = if (editing) draft else ledger
    val companyName = shown.company.name.ifBlank { DEFAULT_COMPANY_NAME }
    val searching = query.isNotBlank()

    BackHandler(enabled = editing) { editing = false }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(companyName, fontWeight = FontWeight.SemiBold)
                        if (editing) {
                            Text(
                                text = "Editing",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                },
                actions = {
                    if (editing) {
                        TopSaveActions(
                            onCancel = { editing = false },
                            onSave = {
                                val cleanName = draft.company.name.trim().ifBlank { DEFAULT_COMPANY_NAME }
                                onSave(draft.copy(company = draft.company.copy(name = cleanName)))
                                editing = false
                            }
                        )
                    } else {
                        Box {
                            IconButton(onClick = { menuOpen = true }) {
                                Icon(Icons.Filled.MoreVert, contentDescription = "More")
                            }
                            CloudStatusDot(
                                dot = cloudDot,
                                onClick = onOpenSettings,
                                modifier = Modifier.align(Alignment.TopEnd)
                            )
                            DropdownMenu(
                                expanded = menuOpen,
                                onDismissRequest = { menuOpen = false }
                            ) {
                                DropdownMenuItem(
                                    text = { Text("Edit") },
                                    onClick = {
                                        menuOpen = false
                                        draft = ledger
                                        editing = true
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Settings") },
                                    onClick = {
                                        menuOpen = false
                                        onOpenSettings()
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Export backup") },
                                    onClick = {
                                        menuOpen = false
                                        onExport()
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Import backup") },
                                    onClick = {
                                        menuOpen = false
                                        confirmImport = true
                                    }
                                )
                            }
                        }
                    }
                }
            )
        }
    ) { inner ->
        LazyColumn(
            state = rememberKeptListState("home"),
            modifier = Modifier
                .fillMaxSize()
                .padding(inner),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item { com.westly.neribogroup.feature.storageroom.ServerOfflineBanner() }
            if (editing) {
                item {
                    OutlinedTextField(
                        value = draft.company.name,
                        onValueChange = {
                            draft = draft.copy(company = draft.company.copy(name = it.take(60)))
                        },
                        label = { Text("Company name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                item {
                    Text(
                        text = "Apps, staff, renewals and company costs are edited inside their own pages.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                item {
                    SearchField(
                        query = query,
                        onQueryChange = { query = it },
                        placeholder = "Search apps, staff, renewals, costs, cases"
                    )
                }
            }

            if (searching && !editing) {
                val appHits = shown.apps.filter { matchesQuery(query, it.name) }
                val staffHits = shown.staff.filter {
                    matchesQuery(query, it.name, it.role, it.email, it.phone)
                }
                val renewalHits = shown.renewals
                    .filter { matchesQuery(query, it.name) }
                    .sortedBy { it.daysLeft(now) }
                val costHits = shown.company.expenses
                    .filter { matchesQuery(query, it.title, it.amount.toString()) }
                    .sortedByDescending { it.dateMillis }
                    .take(20)
                val caseHits = shown.cases
                    .filter {
                        matchesQuery(
                            query, it.ref, it.customerName, it.subject, it.customerEmail,
                            it.appName, it.regulatorRef, it.suitNo
                        )
                    }
                    .sortedByDescending { it.createdMillis }
                    .take(20)

                if (appHits.isEmpty() && staffHits.isEmpty() &&
                    renewalHits.isEmpty() && costHits.isEmpty() && caseHits.isEmpty()
                ) {
                    item {
                        Text(
                            text = "Nothing found for \"" + query.trim() + "\".",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                if (appHits.isNotEmpty()) {
                    item { SectionTitle("Apps") }
                    items(appHits, key = { "app-" + it.id }) { app ->
                        ResultRow(
                            title = app.name,
                            subtitle = formatCount(app.totalUsers) + " users · Profit " +
                                formatNaira(app.profit),
                            onClick = { onOpenApp(app.id) }
                        )
                    }
                }

                if (staffHits.isNotEmpty()) {
                    item { SectionTitle("Staff") }
                    items(staffHits, key = { "staff-" + it.id }) { person ->
                        ResultRow(
                            title = person.name,
                            subtitle = if (person.role.isNotBlank()) person.role
                            else formatNaira(person.monthlyTotal) + " per month",
                            onClick = { onOpenStaff(person.id) }
                        )
                    }
                }

                if (renewalHits.isNotEmpty()) {
                    item { SectionTitle("Renewals") }
                    items(renewalHits, key = { "renewal-" + it.id }) { renewal ->
                        ResultRow(
                            title = renewal.name,
                            subtitle = renewalStatus(renewal.daysLeft(now)),
                            onClick = { onOpenSection(Section.RENEWALS) }
                        )
                    }
                }

                if (caseHits.isNotEmpty()) {
                    item { SectionTitle("Cases") }
                    items(caseHits, key = { "case-" + it.id }) { c ->
                        ResultRow(
                            title = c.ref,
                            subtitle = c.customerName + " · " + c.subject,
                            onClick = { onOpenCase(c.id) }
                        )
                    }
                }

                if (costHits.isNotEmpty()) {
                    item { SectionTitle("Company costs") }
                    items(costHits, key = { "cost-" + it.id }) { entry ->
                        ResultRow(
                            title = entry.title,
                            subtitle = formatNaira(entry.amount) + " · " + formatDate(entry.dateMillis),
                            onClick = { onOpenSection(Section.COSTS) }
                        )
                    }
                }
            } else {
                item { OverviewCard(shown) }

                val storageOver = StorageRules.companyOverKb(shown.assets, shown.apps)
                if (storageOver > 0L && !editing) {
                    item {
                        AttentionCard(
                            text = "Storage is full: sync and backups are stopped",
                            lines = listOf(
                                "Over the company total by " + StorageRules.text(storageOver),
                                "Tap to open Storage"
                            ),
                            onClick = { onOpenSection(Section.STORAGE) }
                        )
                    }
                }

                val attention = shown.renewalsNeedingAttention(now)
                if (attention.isNotEmpty() && !editing) {
                    item {
                        AttentionCard(
                            text = if (attention.size == 1) "1 renewal needs attention"
                            else attention.size.toString() + " renewals need attention",
                            lines = attention.take(3).map { it.name + " · " + renewalStatus(it.daysLeft(now)) },
                            onClick = { onOpenSection(Section.RENEWALS) }
                        )
                    }
                }

                val hostingAttention = HostingEngine.needingAttention(shown, now)
                if (hostingAttention.isNotEmpty() && !editing) {
                    item {
                        AttentionCard(
                            text = if (hostingAttention.size == 1) "1 hosting customer needs attention"
                            else hostingAttention.size.toString() + " hosting customers need attention",
                            lines = hostingAttention.take(3).map {
                                it.name + " · " + HostingEngine.statusText(it.daysLeft(now))
                            },
                            onClick = { onOpenApp(HOSTING_APP_ID) }
                        )
                    }
                }

                val legalDue = if (editing) 0L else shown.cases.sumOf { CaseEngine.amountDueAt(it, effectiveNow) }
                if (legalDue > 0L) {
                    item {
                        AttentionCard(
                            text = "Legal payment due: " + formatNaira(legalDue),
                            lines = listOf("Tap to see the cases"),
                            onClick = onOpenLegal
                        )
                    }
                }

                // Inside the CEO office (onOpenDell is null there) the cards are not shown: every one of them is its
                // own icon on the desktop. On the phone itself nothing changes.
                if (!editing && onOpenDell != null) {
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            SectionTile(
                                title = "Apps",
                                subtitle = countLabel(shown.apps.size, "app", "apps"),
                                modifier = Modifier.weight(1f),
                                onClick = { onOpenSection(Section.APPS) }
                            )
                            SectionTile(
                                title = "Renewals",
                                subtitle = if (attention.isNotEmpty()) attention.size.toString() + " need attention"
                                else shown.renewals.size.toString() + " tracked",
                                modifier = Modifier.weight(1f),
                                highlight = attention.isNotEmpty(),
                                onClick = { onOpenSection(Section.RENEWALS) }
                            )
                        }
                    }
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            SectionTile(
                                title = "Staff",
                                subtitle = countLabel(shown.staff.size, "person", "people"),
                                modifier = Modifier.weight(1f),
                                onClick = { onOpenSection(Section.STAFF) }
                            )
                            SectionTile(
                                title = "Company costs",
                                subtitle = formatNaira(shown.companyExpenses),
                                modifier = Modifier.weight(1f),
                                onClick = { onOpenSection(Section.COSTS) }
                            )
                        }
                    }
                    item {
                        SectionTile(
                            title = "Google Play Balance",
                            subtitle = formatNaira(shown.playBalanceTotal) + " waiting to withdraw",
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { onOpenSection(Section.PLAY) }
                        )
                    }
                    item {
                        SectionTile(
                            title = "Apple Store Balance",
                            subtitle = formatNaira(shown.appleBalanceTotal) + " waiting to withdraw",
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { onOpenSection(Section.APPLE) }
                        )
                    }
                    item {
                        SectionTile(
                            title = "Paystack Balance",
                            subtitle = formatNaira(shown.paystackBalanceTotal) + " waiting to withdraw",
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { onOpenSection(Section.PAYSTACK) }
                        )
                    }
                    item {
                        val openCases = shown.cases.count {
                            !CaseEngine.isFinal(CaseEngine.statusAt(it, effectiveNow))
                        }
                        SectionTile(
                            title = "Customer Service & Complaints",
                            subtitle = if (shown.cases.isEmpty()) "No complaints" else "$openCases open",
                            extra = if (legalDue > 0L) " · " + formatNaira(legalDue) + " due" else null,
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { onOpenSection(Section.CASES) }
                        )
                    }
                    item {
                        // The $ account is shown on its own. It is never added to the profit above.
                        SectionTile(
                            title = "\$ Account",
                            subtitle = formatUsd(shown.software.usdBalanceCents) + " waiting to convert",
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { onOpenSection(Section.USD) }
                        )
                    }
                    item {
                        // The last tile: Socials, with the followers of all platforms added together.
                        SectionTile(
                            title = "Socials",
                            subtitle = formatCount(SocialsRules.totalFollowers(shown.socials)) + " followers in total",
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { onOpenSection(Section.SOCIALS) }
                        )
                    }
                    item {
                        SectionTile(
                            title = "Company documents",
                            subtitle = shown.assets.documents.size.toString() + " documents",
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { onOpenSection(Section.DOCS) }
                        )
                    }
                    item {
                        SectionTile(
                            title = "Equipment",
                            subtitle = shown.assets.tools.size.toString() + " items · " +
                                shown.assets.tools.sumOf { it.quantity } + " units",
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { onOpenSection(Section.TOOLS) }
                        )
                    }
                    // Sites belong to the Neribo Deploy app only, so the tile is there only when that app is.
                    if (shown.apps.any { it.googlePlayEnabled && it.isDeployApp }) {
                        item {
                            SectionTile(
                                title = "Neribo Deploy sites",
                                subtitle = formatCount(shown.apps.filter { it.googlePlayEnabled && it.deployTracking }.sumOf { it.totalSites }) + " sites deployed",
                                modifier = Modifier.fillMaxWidth(),
                                onClick = { onOpenSection(Section.DEPLOY) }
                            )
                        }
                    }
                    item {
                        SectionTile(
                            title = "Storage",
                            subtitle = formatStorageKb(StorageRules.usedKb(shown.apps)) + " used" +
                                (if (shown.assets.storageTotalMb > 0L) " of " + formatStorageKb(shown.assets.storageTotalMb * 1024L) else ""),
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { onOpenSection(Section.STORAGE) }
                        )
                    }
                    item {
                        SectionTile(
                            title = "Outreach Mail",
                            subtitle = countLabel(shown.promo.outreach.size, "email", "emails"),
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { onOpenSection(Section.OUTREACH) }
                        )
                    }
                    item {
                        SectionTile(
                            title = "Brand Ambassadors",
                            subtitle = countLabel(shown.promo.ambassadors.size, "ambassador", "ambassadors"),
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { onOpenSection(Section.AMBASSADORS) }
                        )
                    }
                    item {
                        SectionTile(
                            title = "Promo Studio",
                            subtitle = countLabel(shown.promo.videos.size, "video", "videos"),
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { onOpenSection(Section.PROMO) }
                        )
                    }
                    // The Storage room and the Dell office are their own apps now (Storage Room and NCO), so this
                    // app has no tile for them.
                }
            }

            item { Spacer(modifier = Modifier.height(8.dp)) }
        }
    }

    if (confirmImport) {
        ConfirmDialog(
            heading = "Import backup?",
            message = "This replaces everything on this phone with the backup file.",
            confirmLabel = "Choose file",
            onConfirm = {
                confirmImport = false
                onImport()
            },
            onDismiss = { confirmImport = false }
        )
    }
}

private fun countLabel(count: Int, one: String, many: String): String =
    if (count == 1) "1 $one" else "$count $many"

@Composable
private fun OverviewCard(ledger: Ledger) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer
        )
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = "Profit",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onPrimaryContainer
            )
            Text(
                text = formatNaira(ledger.profit),
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                color = profitColor(ledger.profit)
            )
            Spacer(modifier = Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Income",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    Text(
                        text = formatNaira(ledger.totalIncome),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Expenses",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    Text(
                        text = formatNaira(ledger.totalExpenses),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Apps spend " + formatNaira(ledger.appExpenses) +
                    " + company costs " + formatNaira(ledger.companyExpenses) +
                    " + staff pay " + formatNaira(ledger.staffPaid),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AttentionCard(text: String, lines: List<String>, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer
        )
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = text,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onErrorContainer
            )
            Spacer(modifier = Modifier.height(6.dp))
            for (line in lines) {
                Text(
                    text = line,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onErrorContainer
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SectionTile(
    title: String,
    subtitle: String,
    modifier: Modifier,
    onClick: () -> Unit,
    highlight: Boolean = false,
    /** Extra text after the subtitle, shown in the error colour (for example money that is due). */
    extra: String? = null
) {
    val subtitleColor: Color =
        if (highlight) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
    Card(
        onClick = onClick,
        modifier = modifier,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(4.dp))
            val errorColor = MaterialTheme.colorScheme.error
            Text(
                text = buildAnnotatedString {
                    append(subtitle)
                    if (extra != null) {
                        withStyle(SpanStyle(color = errorColor)) { append(extra) }
                    }
                },
                style = MaterialTheme.typography.bodySmall,
                color = subtitleColor,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ResultRow(title: String, subtitle: String, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

private fun formatStorageKb(kb: Long): String = storageText(kb)
