package com.hwezah.grabber

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import com.hwezah.grabber.design.StretchRow
import com.hwezah.grabber.design.SheetRow
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.composables.icons.lucide.R as L
import com.hwezah.grabber.design.BottomSheet
import com.hwezah.grabber.design.Button
import com.hwezah.grabber.design.CARD
import com.hwezah.grabber.design.EDGE
import com.hwezah.grabber.design.Ink
import com.hwezah.grabber.design.Lc
import com.hwezah.grabber.design.Note
import com.hwezah.grabber.design.Tap
import com.hwezah.grabber.design.Toggle
import com.hwezah.grabber.design.Type
import com.hwezah.grabber.design.frost
import com.hwezah.grabber.design.solo

@Composable
fun BrowserPage() {
    val focus = LocalFocusManager.current
    var typing by remember { mutableStateOf(false) }
    var input by remember { mutableStateOf("") }
    var picking by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var tabsOpen by remember { mutableStateOf(false) }
    /** "bookmarks" or "history" while that list is open. */
    var places by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Browser.url, typing, Browser.current) { if (!typing) input = Browser.url }
    BackHandler(enabled = Browser.canBack && !Browser.fullScreen) { Browser.back() }
    BackHandler(enabled = Browser.fullScreen) { Browser.exitFull?.invoke() }
    val site = Browser.url.isNotBlank() && Media.looksLikeSite(Browser.url)
    // The address bar slides away as the page is read down and comes back on the way up; always there while typing,
    // on a blank tab, and the moment a new page opens.
    val startDown = remember { Browser.goingDown }
    val startUp = remember { Browser.goingUp }
    var barShown by remember { mutableStateOf(true) }
    LaunchedEffect(Browser.goingDown) { if (Browser.goingDown != startDown) barShown = false }
    LaunchedEffect(Browser.goingUp) { if (Browser.goingUp != startUp) barShown = true }
    LaunchedEffect(Browser.url, Browser.current) { barShown = true }
    val showBar = barShown || typing || Browser.url.isBlank()
    // One frosted dark background for the whole tab: behind the bar and the blank page alike.
    Box(Modifier.fillMaxSize().background(Ink.bg).frost(RoundedCornerShape(0.dp), alpha = 0.03f)) {
            // The page keeps one steady full-screen size; the bar floats over its top rather than resizing it,
            // so hiding the bar never reflows the page (which fed scroll events back and made the bars fight).
            Box(Modifier.fillMaxSize().statusBarsPadding()) {
                // The current tab's page, swapped in when the tab changes.

                // Pulled down at the top of a page, it loads again: the page sits in a frame inside the platform's
                // pull-to-refresh, which asks the page itself whether it can still scroll up.
                val pullColor = Ink.green.toArgb()
                val pullFace = Ink.surface.toArgb()
                AndroidView(
                    factory = { ctx ->
                        androidx.swiperefreshlayout.widget.SwipeRefreshLayout(ctx).apply {
                            addView(android.widget.FrameLayout(ctx).apply { tag = "page" }, android.view.ViewGroup.LayoutParams(-1, -1))
                            setColorSchemeColors(pullColor)
                            setProgressBackgroundColorSchemeColor(pullFace)
                            setOnChildScrollUpCallback { _, _ -> Browser.tab.web?.canScrollVertically(-1) ?: false }
                            setOnRefreshListener {
                                Browser.reload()
                                postDelayed({ isRefreshing = false }, 900)
                            }
                        }
                    },
                    update = { pull ->
                        val frame = pull.findViewWithTag<android.widget.FrameLayout>("page") ?: return@AndroidView
                        Browser.rebuilt // a crashed page's tab gets its new view here
                        val w = Browser.view(frame.context, Browser.tab)
                        if (w.parent !== frame) {
                            (w.parent as? android.view.ViewGroup)?.removeView(w)
                            frame.removeAllViews()
                            frame.addView(w, android.view.ViewGroup.LayoutParams(-1, -1))
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )
                // Nothing open yet: a bare, dark frosted page.
                // Bookmarks live behind ⋮ › Bookmarks, not on the page.
                if (Browser.url.isEmpty()) Box(Modifier.fillMaxSize().background(Ink.bg).frost(RoundedCornerShape(0.dp), alpha = 0f, grain = 0.6f)) {
                    if (Browser.tab.incognito) Note(
                        "Incognito. Pages you visit here aren't kept in history" +
                            if (Browser.trulyPrivate) ", and their cookies and sign-ins are forgotten when you close the last incognito tab." else ". This phone's WebView can't keep sign-ins apart: they're shared with your other tabs.",
                        Modifier.padding(start = 18.dp, end = 18.dp, top = 90.dp),
                    )
                }
                // The main page failed to load: over the blank page, say why with a Try Again — so a dropped connection
                // or a dead site reads as a problem to retry, not a silent white page with the address still in the bar.
                Browser.failed?.let { why ->
                    Box(Modifier.fillMaxSize().background(Ink.bg).frost(RoundedCornerShape(0.dp), alpha = 0f, grain = 0.6f), contentAlignment = Alignment.Center) {
                        Column(Modifier.fillMaxWidth().padding(horizontal = 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(why, style = Type.body.copy(color = Ink.text), textAlign = TextAlign.Center)
                            Tap({ Browser.retry() }, Modifier.padding(top = 18.dp), RoundedCornerShape(10.dp)) {
                                Row(Modifier.frost(RoundedCornerShape(10.dp)).padding(horizontal = 20.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Lc(L.drawable.lucide_ic_rotate_cw, tint = Ink.red, size = 16.dp)
                                    Text("  Try Again", style = Type.label.copy(color = Ink.red, fontWeight = FontWeight.SemiBold))
                                }
                            }
                        }
                    }
                }
            }
        // Pull-to-refresh (as WatchHub's): a ring that eases down and fills as the page is drawn down from its top,
        // released past the line it reloads. Driven by [Browser.pullProgress] from the page's own touch.
        val pull = Browser.pullProgress
        if (pull > 0.02f) Box(
            Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = (60 + 26 * pull.coerceAtMost(1.4f)).dp)
                .size(34.dp).clip(RoundedCornerShape(50)).frost(RoundedCornerShape(50)),
            contentAlignment = Alignment.Center,
        ) {
            androidx.compose.material3.CircularProgressIndicator(
                progress = { pull.coerceIn(0.05f, 1f) },
                modifier = Modifier.size(21.dp), color = Ink.red, strokeWidth = 2.dp,
                trackColor = Color.White.copy(alpha = 0.25f),
            )
        }
        // Over the page's top: the address bar (sliding up reading down, back going up), the load line and the stopped-jump bar.
        Column(Modifier.align(Alignment.TopCenter).fillMaxWidth().statusBarsPadding()) {
            // The bar: tabs, the address, what's on the page to download, and the menu.
            androidx.compose.animation.AnimatedVisibility(
                visible = showBar,
                enter = androidx.compose.animation.slideInVertically { -it } + androidx.compose.animation.fadeIn(),
                exit = androidx.compose.animation.slideOutVertically { -it } + androidx.compose.animation.fadeOut(),
            ) {
            // One flat frosted bar across the whole top — no float, no rounding, no side or top margin (as WatchHub's);
            // the address has no box, only its green cursor. The load line sits flush under it. It uses the same frosted
            // base as the app's nav bar ([PillBar]: Ink.bg at alpha 0.02), so the two match (the owner's ask).
            val barShape = RoundedCornerShape(0.dp)
            Row(
                Modifier.fillMaxWidth().height(58.dp).frost(barShape, Ink.bg, alpha = 0.02f).padding(start = 10.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Tabs: a squircle with how many are open; an incognito tab shows the mask instead.
                Tap({ tabsOpen = true }, Modifier.size(42.dp), RoundedCornerShape(8.dp)) {
                    Box(contentAlignment = Alignment.Center) {
                        if (Browser.tab.incognito) Lc(L.drawable.lucide_ic_venetian_mask, tint = Ink.red, size = 26.dp)
                        else Box(
                            Modifier.size(28.dp).border(1.6.dp, Ink.text, RoundedCornerShape(7.dp)),
                            contentAlignment = Alignment.Center,
                        ) { Text("${Browser.tabs.size}", style = Type.meta.copy(color = Ink.text, fontWeight = FontWeight.Bold)) }
                    }
                }
                Spacer(Modifier.width(8.dp))
                Row(
                    Modifier.weight(1f).padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.weight(1f)) {
                        if (input.isEmpty()) Text("Search or type an address", style = Type.label.copy(color = Ink.faint), maxLines = 1)
                        BasicTextField(
                            input, { input = it },
                            Modifier.fillMaxWidth().onFocusChanged { typing = it.isFocused },
                            singleLine = true, cursorBrush = SolidColor(Ink.green),
                            // A taller line, so the blinking cursor stands taller; the text stays centred in it.
                            textStyle = Type.label.copy(
                                lineHeight = 28.sp,
                                lineHeightStyle = androidx.compose.ui.text.style.LineHeightStyle(
                                    androidx.compose.ui.text.style.LineHeightStyle.Alignment.Center,
                                    androidx.compose.ui.text.style.LineHeightStyle.Trim.None,
                                ),
                            ),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                            // Go with the same address (or a blank box) reloads, so Go always refreshes — and reload revives a dead page.
                            keyboardActions = KeyboardActions(onGo = {
                                val t = input.trim()
                                if (t.isNotEmpty() && t != Browser.url) Browser.go(t) else Browser.reload()
                                focus.clearFocus()
                            }),
                        )
                    }
                    // The clear X, bigger.
                    if (input.isNotEmpty()) Tap({ input = "" }, Modifier.size(44.dp), CircleShape) {
                        Box(contentAlignment = Alignment.Center) { Lc(L.drawable.lucide_ic_x, tint = Ink.text, size = 24.dp) }
                    }
                }
                // What this page has that can be downloaded, with a count.
                Tap({ picking = true }, Modifier.size(width = 44.dp, height = 46.dp), CircleShape) {
                    Box(contentAlignment = Alignment.Center) {
                        Lc(L.drawable.lucide_ic_download, tint = if (Browser.found.isNotEmpty() || site) Ink.green else Ink.text, size = 22.dp)
                        if (Browser.found.isNotEmpty()) Box(
                            Modifier.align(Alignment.TopEnd).padding(top = 4.dp, end = 2.dp).size(17.dp).clip(CircleShape).background(Ink.green),
                            contentAlignment = Alignment.Center,
                        ) { Text("${Browser.found.size.coerceAtMost(99)}", style = Type.meta.copy(fontSize = 10.sp, color = Color.White, fontWeight = FontWeight.Bold)) }
                    }
                }
                Tap({ menu = true }, Modifier.size(width = 30.dp, height = 44.dp), CircleShape) {
                    Box(contentAlignment = Alignment.Center) { Lc(L.drawable.lucide_ic_ellipsis_vertical, tint = Ink.text, size = 22.dp) }
                }
            }
            }
            // A thin loading strip flush under the bar: progress in the accent on a faint white track (the owner's ask),
            // so a page still coming always shows. A sliver stays until it's done.
            if (Browser.loading) Box(Modifier.fillMaxWidth().height(3.dp).background(Color.White.copy(alpha = 0.14f))) {
                Box(Modifier.fillMaxWidth((Browser.progress / 100f).coerceIn(0.04f, 1f)).height(3.dp).background(Ink.red))
            }
            // A jump to another site was stopped: say where, with a way through.
            Browser.tab.stopped?.let { to ->
                Row(
                    Modifier.fillMaxWidth().background(Ink.surface).padding(start = EDGE + 4.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "Stopped a jump to ${android.net.Uri.parse(to).host.orEmpty().removePrefix("www.")}",
                        Modifier.weight(1f), style = Type.meta, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    Tap({ Browser.openStopped() }, Modifier.height(40.dp), RoundedCornerShape(6.dp)) {
                        Box(Modifier.padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
                            Text("Open anyway", style = Type.meta.copy(color = Ink.red, fontWeight = FontWeight.SemiBold))
                        }
                    }
                    Icon(L.drawable.lucide_ic_x, true) { Browser.tab.stopped = null }
                }
            }
        }
        // A globe heads it in place of a word; back, forward, reload, the VPN switch and the bookmark mark beside it.
        if (menu) BottomSheet(
            "", { menu = false }, icon = L.drawable.lucide_ic_globe, iconTint = Ink.text,
            actions = {
                val context = androidx.compose.ui.platform.LocalContext.current
                Row(verticalAlignment = Alignment.CenterVertically) {
                    listOf(
                        L.drawable.lucide_ic_arrow_left to { Browser.back() },
                        L.drawable.lucide_ic_arrow_right to { Browser.forward() },
                        L.drawable.lucide_ic_rotate_cw to { Browser.reload() },
                    ).forEach { (icon, go) ->
                        Tap({ go(); menu = false }, Modifier.size(40.dp), CircleShape) {
                            Box(contentAlignment = Alignment.Center) { Lc(icon, tint = Ink.text, size = 21.dp) }
                        }
                    }
                    Spacer(Modifier.width(6.dp))
                    VpnSwitch(onNoConfig = { android.widget.Toast.makeText(context, "Add a VPN config first: Settings › VPN", android.widget.Toast.LENGTH_LONG).show() })

                }
            },
        ) {
            Column(Modifier.padding(horizontal = CARD)) {
                if (Browser.url.isNotBlank())
                    SheetRow(L.drawable.lucide_ic_download, "Grab this page's video", { menu = false; Capture.offer(Browser.url, Browser.title, browser = true, page = Browser.url) }, tint = Ink.green)
                SheetRow(if (Browser.tab.incognito) L.drawable.lucide_ic_venetian_mask else L.drawable.lucide_ic_plus, if (Browser.tab.incognito) "New incognito tab" else "New tab", { Browser.newTab(incognito = Browser.tab.incognito); menu = false })
                SheetRow(L.drawable.lucide_ic_x, "Close tab", { Browser.close(Browser.current); menu = false })
                // This page bookmarked or not: a switch.
                if (Browser.url.isNotEmpty()) {
                    var marked by remember(Browser.url) { mutableStateOf(Places.isBookmarked(Browser.url)) }
                    val flip = { Places.toggleBookmark(Browser.url, Browser.title); marked = !marked }
                    SheetRow(L.drawable.lucide_ic_bookmark_plus, "Bookmark this page", flip, trailing = { Toggle(marked, { flip() }) })
                }
                SheetRow(L.drawable.lucide_ic_bookmark, "Bookmarks", { menu = false; places = "bookmarks" })
                SheetRow(L.drawable.lucide_ic_history, "History", { menu = false; places = "history" })
                if (Browser.url.isNotBlank()) {
                    val here = Browser.siteOf(android.net.Uri.parse(Browser.url).host)
                    val allowed = here in Browser.allowJumps
                    // A setting, so a switch: flipping it (or the row) lets this site's jumps through or stops them.
                    val flip = { if (allowed) Browser.allowJumps.remove(here) else Browser.allowJumps.add(here); Unit }
                    SheetRow(L.drawable.lucide_ic_shield, "Allow redirects on $here", flip, hint = "Let this site send you to other sites",
                        trailing = { Toggle(allowed, { flip() }) })
                }
            }
        }
        places?.let { which ->
            val list = if (which == "bookmarks") Places.bookmarks else Places.history
            BottomSheet(if (which == "bookmarks") "Bookmarks" else "History", { places = null }, icon = if (which == "bookmarks") L.drawable.lucide_ic_bookmark else L.drawable.lucide_ic_history) {
                Column(Modifier.padding(horizontal = CARD)) {
                    if (list.isEmpty()) Note(if (which == "bookmarks") "No bookmarks yet. Open ⋮ on a page and tap Bookmark." else "Pages you visit show up here.")
                    Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                        list.toList().forEach { p ->
                            PlaceRow(p, onOpen = { Browser.go(p.url); places = null }) {
                                if (which == "bookmarks") Places.removeBookmark(p) else Places.removeVisit(p)
                            }
                        }
                    }
                    if (which == "history" && list.isNotEmpty()) {
                        Spacer(Modifier.height(6.dp))
                        SheetRow(L.drawable.lucide_ic_trash_2, "Clear history", { Places.clearHistory() }, danger = true)
                    }
                }
            }
        }
        // The incognito mask at the heading's far end: a new incognito tab.
        if (tabsOpen) BottomSheet("Tabs", { tabsOpen = false }, icon = L.drawable.lucide_ic_copy, actions = {
            Tap({ Browser.newTab(incognito = true); tabsOpen = false }, Modifier.size(44.dp), CircleShape) {
                Box(contentAlignment = Alignment.Center) { Lc(L.drawable.lucide_ic_venetian_mask, tint = Ink.text, size = 24.dp) }
            }
        }) {
            Column(Modifier.padding(horizontal = CARD)) {
                Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState())) {
                    Browser.tabs.forEachIndexed { i, t ->
                        val on = i == Browser.current
                        Tap({ Browser.select(i); tabsOpen = false }, Modifier.fillMaxWidth(), RoundedCornerShape(8.dp)) {
                            Row(
                                Modifier.background(if (on) Ink.text.copy(alpha = 0.07f) else Color.Transparent).padding(start = 12.dp, top = 6.dp, bottom = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Lc(if (t.incognito) L.drawable.lucide_ic_venetian_mask else L.drawable.lucide_ic_globe, tint = if (on) Ink.red else Ink.muted, size = 18.dp)
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(t.title.ifBlank { if (t.url.isBlank()) (if (t.incognito) "Incognito tab" else "New tab") else t.url }, style = Type.label.copy(fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (t.url.isNotBlank()) Text(t.url, style = Type.meta, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                Icon(L.drawable.lucide_ic_x, true) { Browser.close(i) }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                SheetRow(L.drawable.lucide_ic_plus, "New tab", { Browser.newTab(); tabsOpen = false })
                SheetRow(L.drawable.lucide_ic_venetian_mask, "New incognito tab", { Browser.newTab(incognito = true); tabsOpen = false })
            }
        }
        if (picking) BottomSheet("On this page", { picking = false }, icon = L.drawable.lucide_ic_radar, iconTint = Ink.green) {
            Column(Modifier.padding(horizontal = CARD)) {
                if (site) {
                    SheetRow(L.drawable.lucide_ic_download, "Grab this page's video", {
                        picking = false
                        Capture.offer(Browser.url, Browser.title, browser = true, page = Browser.url)
                    }, tint = Ink.green)
                    Spacer(Modifier.height(4.dp))
                }
                if (Browser.found.isEmpty()) Note("Nothing loaded yet. Start the video playing and it will show up here.")
                Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState())) {
                    Browser.found.forEach { s ->
                        Tap({
                            picking = false
                            Capture.offer(s.url, s.title.ifBlank { null }, Browser.headersFor(s), browser = true, page = s.page.ifBlank { Browser.url })
                        }, Modifier.fillMaxWidth(), RoundedCornerShape(6.dp)) {
                            Row(Modifier.padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) {
                                    Lc(
                                        when {
                                            "HLS" in s.kind || "Stream" in s.kind || s.kind == "Video" -> L.drawable.lucide_ic_film
                                            s.kind == "Audio" -> L.drawable.lucide_ic_music
                                            s.kind == "Torrent" -> L.drawable.lucide_ic_magnet
                                            else -> L.drawable.lucide_ic_file
                                        },
                                        tint = Ink.green, size = 24.dp,
                                    )
                                }
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(s.kind, style = Type.label.copy(fontWeight = FontWeight.SemiBold))
                                    Text(s.detail.ifBlank { s.url.substringBefore('?').substringAfterLast('/').ifBlank { s.url } }, style = Type.meta, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
                if (Browser.blocked > 0) com.hwezah.grabber.design.Note("${Browser.blocked} ads and trackers blocked on this page", Modifier.padding(top = 8.dp), small = true)
            }
        }
    }
}

private val BAR = 54.dp

@Composable
private fun Icon(icon: Int, enabled: Boolean, onClick: () -> Unit) {
    Tap({ if (enabled) onClick() }, Modifier.size(44.dp), CircleShape) {
        Box(contentAlignment = Alignment.Center) { Lc(icon, tint = if (enabled) Ink.text else Ink.faint, size = 22.dp) }
    }
}

/** A bookmark or a visited page: its title and address; tap to open, ✕ to remove. */
@Composable
private fun PlaceRow(p: Place, onOpen: () -> Unit, onRemove: (() -> Unit)?) {
    Tap(onOpen, Modifier.fillMaxWidth(), RoundedCornerShape(8.dp)) {
        Row(Modifier.padding(vertical = 8.dp, horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(p.title, style = Type.label.copy(fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(p.url.removePrefix("https://").removePrefix("http://").removePrefix("www."), style = Type.meta, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (onRemove != null) Icon(L.drawable.lucide_ic_x, true, onRemove)
        }
    }
}
