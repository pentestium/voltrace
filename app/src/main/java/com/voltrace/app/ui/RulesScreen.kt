package com.voltrace.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.voltrace.app.MainViewModel
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Switch
import androidx.compose.ui.platform.LocalContext
import androidx.fragment.app.FragmentActivity
import com.voltrace.app.Lock
import com.voltrace.app.R
import com.voltrace.app.data.GeoIp
import java.text.NumberFormat
import java.util.Locale

/** Country and domain blocking for the watched apps. */
@Composable
fun RulesScreen(vm: MainViewModel, guard: (() -> Unit) -> Unit, onOpenBlocklists: () -> Unit) {
    val activity = LocalContext.current as FragmentActivity
    val lists by vm.lists.collectAsStateWithLifecycle()
    val appLock by vm.appLock.collectAsStateWithLifecycle()
    var lockError by remember { mutableStateOf(false) }
    val scheme = MaterialTheme.colorScheme
    val countries by vm.blockedCountries.collectAsStateWithLifecycle()
    val domains by vm.blockedDomains.collectAsStateWithLifecycle()
    var picking by remember { mutableStateOf(false) }
    var domain by rememberSaveable { mutableStateOf("") }
    var domainError by remember { mutableStateOf(false) }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 16.dp)
    ) {
        ScreenTitle("Rules")
        Text(
            "These apply to every app you marked Watch. Apps marked Block are already cut off completely.",
            style = MaterialTheme.typography.bodyMedium,
            color = scheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp),
        )

        Spacer(Modifier.height(12.dp))
        BorderCard(
            Modifier
                .fillMaxWidth()
                .clickable(onClickLabel = "Open blocklists", onClick = onOpenBlocklists)
        ) {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                IconCircle(R.drawable.ic_block)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    val blocking = lists.values.count { it.blocking }
                    val domains = lists.values.filter { it.blocking }.sumOf { it.domains }
                    Text("Blocklists", style = MaterialTheme.typography.titleMedium)
                    Text(
                        if (blocking == 0) "Block known ad, tracker and malware servers"
                        else "$blocking on · ${NumberFormat.getIntegerInstance().format(domains)} domains blocked",
                        style = MaterialTheme.typography.bodyMedium,
                        color = scheme.onSurfaceVariant,
                    )
                }
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = scheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.height(10.dp))
        BorderCard(Modifier.fillMaxWidth()) {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                IconCircle(R.drawable.ic_shield_fill)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text("App lock", style = MaterialTheme.typography.titleMedium)
                    Text(
                        if (lockError) "Set up a fingerprint or screen lock in the phone's settings first."
                        else "Ask for fingerprint or screen-lock PIN before rules can be changed",
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (lockError) scheme.error else scheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Switch(
                    checked = appLock,
                    onCheckedChange = { on ->
                        if (!Lock.available(activity)) {
                            lockError = true
                        } else {
                            // Turning the lock on or off always asks, even inside the unlocked window.
                            lockError = false
                            Lock.prompt(activity) {
                                vm.markUnlocked()
                                vm.setAppLock(on)
                            }
                        }
                    },
                )
            }
        }

        SectionLabel("Blocked countries")
        if (countries.isEmpty()) {
            Text("No country is blocked.", style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
        }
        for (code in countries.sortedBy { GeoIp.name(it) }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(GeoIp.flag(code), fontSize = 22.sp)
                Spacer(Modifier.width(12.dp))
                Text(GeoIp.name(code), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                IconButton(onClick = { guard { vm.setCountryBlocked(code, false) } }) {
                    Icon(Icons.Filled.Delete, contentDescription = "Unblock ${GeoIp.name(code)}")
                }
            }
            HorizontalDivider()
        }
        Spacer(Modifier.height(8.dp))
        FilledTonalButton(onClick = { picking = true }, shape = MaterialTheme.shapes.small) { Text("Add country") }

        SectionLabel("Blocked domains", Modifier.padding(top = 12.dp))
        OutlinedTextField(
            value = domain,
            onValueChange = {
                domain = it
                domainError = false
            },
            label = { Text("Domain") },
            placeholder = { Text("ads.example.com") },
            singleLine = true,
            isError = domainError,
            supportingText = if (domainError) {
                { Text("Enter a domain like example.com") }
            } else null,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        FilledTonalButton(
            onClick = {
                guard { if (vm.addBlockedDomain(domain)) domain = "" else domainError = true }
            },
            shape = MaterialTheme.shapes.small,
        ) { Text("Block domain") }
        Spacer(Modifier.height(4.dp))
        for (d in domains.sorted()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(d, style = MonoSmall.copy(fontSize = 14.sp), modifier = Modifier.weight(1f))
                IconButton(onClick = { guard { vm.removeBlockedDomain(d) } }) {
                    Icon(Icons.Filled.Delete, contentDescription = "Unblock $d")
                }
            }
            HorizontalDivider()
        }
        Text(
            "Blocking a domain also blocks everything under it. An app that uses its own encrypted DNS and hides the site name can get around a domain rule; a country rule cannot be bypassed that way.",
            style = MaterialTheme.typography.bodySmall,
            color = scheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 16.dp),
        )
    }

    if (picking) {
        val all = remember {
            Locale.getISOCountries().map { it to Locale("", it).displayCountry }.sortedBy { it.second }
        }
        var query by remember { mutableStateOf("") }
        val shown = remember(query, countries) {
            all.filter { it.first !in countries && (query.isBlank() || it.second.contains(query, true) || it.first.equals(query.trim(), true)) }
        }
        AlertDialog(
            onDismissRequest = { picking = false },
            title = { Text("Block a country") },
            text = {
                Column {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        label = { Text("Search countries") },
                        singleLine = true,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    LazyColumn(Modifier.height(320.dp)) {
                        items(shown, key = { it.first }) { (code, name) ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        picking = false
                                        guard { vm.setCountryBlocked(code, true) }
                                    }
                                    .padding(vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(GeoIp.flag(code), fontSize = 20.sp)
                                Spacer(Modifier.width(12.dp))
                                Text(name, style = MaterialTheme.typography.bodyLarge)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { picking = false }) { Text("Cancel") } },
        )
    }
}
