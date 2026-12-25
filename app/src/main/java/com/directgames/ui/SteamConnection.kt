package com.directgames.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.directgames.R
import com.directgames.stores.SteamServers
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

private val GOOD = Color(0xFF4ADE80)
private val FAIR = Color(0xFFFACC15)
private val POOR = Color(0xFFF87171)

/** Opens [ConnectionSheet]. */
@Composable
fun Cog(modifier: Modifier = Modifier, onClick: () -> Unit) = Box(modifier.choice(CircleShape, onClick = onClick).background(Color.White.copy(alpha = 0.12f)).size(38.dp), contentAlignment = Alignment.Center) {
    Image(painterResource(R.drawable.cog), "Steam connection", Modifier.size(20.dp))
}

/** Which of Steam's servers is used, and what the servers and this network are like. */
@Composable
fun ConnectionSheet(onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var picking by remember { mutableStateOf(false) }
    fun run(what: () -> Unit) { scope.launch(Dispatchers.IO) { what() } }
    val s = SteamServers
    LaunchedEffect(Unit) { run { s.load(); if (s.times == null) s.test() } }
    LaunchedEffect(Unit) { run { if (s.network == null) s.testNetwork() } }
    val best = s.fastest?.let { (id, ms) -> s.places.firstOrNull { it.id == id }?.let { "${it.city}, $ms ms" } }
    if (picking) {
        Sheet("Server", { picking = false }, bottom = { PillButton("Test servers", enabled = !s.testing) { run(s::test) } }) {
            Line("Automatic", if (s.testing) "Testing…" else best, chosen = s.chosen.isEmpty()) { run { s.choose("") }; picking = false }
            val times = s.times
            for (p in s.places.sortedWith(compareBy({ times?.get(it.id) ?: Long.MAX_VALUE }, { it.name }))) {
                val ms = times?.get(p.id)
                Line(p.name, if (ms != null) "$ms ms" else if (times != null && !s.testing) "No answer" else null, chosen = p.id == s.chosen, tint = when { ms == null -> null; ms < 100 -> GOOD; ms < 200 -> FAIR; else -> POOR }, id = p.id) { run { s.choose(p.id) }; picking = false }
            }
        }
        return
    }
    Sheet("Steam connection", onClose) {
        Line("Server", s.places.firstOrNull { it.id == s.chosen }?.name ?: "Automatic", open = false) { picking = true }
        Line("Test servers", if (s.testing) "Testing…" else best ?: if (s.times != null) "No answer" else null) { run(s::test) }
        Line("Test network", if (s.asking) "Testing…" else when (s.network) { "open" -> "Good for online games"; "strict" -> "Too strict for some games"; "blocked" -> "Blocks online games"; "" -> "No answer"; else -> null }, tint = when (s.network) { "open" -> GOOD; "strict" -> FAIR; "blocked" -> POOR; else -> null }.takeIf { !s.asking }) { run(s::testNetwork) }
    }
}
