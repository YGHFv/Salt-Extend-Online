@file:OptIn(androidx.compose.runtime.InternalComposeApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class, com.xuncorp.spw.workshop.api.UnstableSpwWorkshopApi::class)

package io.github.yghfv.saltneri.plugin.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.border
import androidx.compose.foundation.Image
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.window.rememberCursorPositionProvider
import com.xuncorp.spw.workshop.api.hook.ComposableHook
import com.xuncorp.spw.workshop.api.hook.UiHookCall
import io.github.yghfv.saltneri.plugin.auth.AccountPlatform
import io.github.yghfv.saltneri.plugin.auth.AccountLoginController
import io.github.yghfv.saltneri.plugin.library.Catalog
import io.nayuki.qrcodegen.QrCode
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.collect

/** Compiled with the host Kotlin/Compose ABI; only private bindings use reflection. */
class SaltNativeContent(private val ui: SaltNativeUi) : ComposableHook() {
    @Composable
    override fun Content(call: UiHookCall) {
        ui.navigator(currentComposer)
        val style=ui.readSidebarStyle(currentComposer)
        SideEffect {ui.publishSidebarStyle(style)}
        if (ui.isMusicLibrary(call.getArgument(0))) {
            // A LazyColumn item can contain multiple vertically placed elements.
            Column { SidebarEntries(ui) }
        }
    }
    companion object {
        @JvmStatic
        @Suppress("UNCHECKED_CAST")
        fun startupProvider(home: StartupHomeNavigation, original: Any): Any {
            val display = original as @Composable () -> Unit
            val content: @Composable () -> Unit = {
                val navigator = home.navigator(currentComposer)
                if (home.showContent(navigator, currentComposer)) {
                    val route = navigator.navBackStack.lastOrNull()
                    LaunchedEffect(navigator, route) { home.remember(navigator, route) }
                    display()
                }
            }
            return content
        }
        @JvmStatic
        @Suppress("UNCHECKED_CAST")
        fun provider(ui: SaltNativeUi, original: Any): Any {
            val fallback = original as @Composable (Any) -> Unit
            val content: @Composable (Any) -> Unit = { key ->
                val platform = ui.dispatch(key)
                if(ui.settingsPage(key)) SettingsConfigurationPage(ui,ui.settingsPageKind(key))
                else if (platform == null) fallback(key)
                else (ui.entry(platform) as @Composable (Any) -> Unit)(key)
            }
            return content
        }
        @JvmStatic
        fun entry(ui: SaltNativeUi, platform: AccountPlatform): Any {
            val content: @Composable (Any) -> Unit = {
                val style = ui.sidebarStyle() ?: ui.defaultSidebarStyle(currentComposer)
                CompositionLocalProvider(ui.styleLocal().provides(style)) { OnlinePage(ui, platform) }
            }
            return content
        }
    }
}

@Composable
private fun SidebarEntries(ui: SaltNativeUi) {
    ui.navigator(currentComposer)
    val style = ui.readSidebarStyle(currentComposer)
    SideEffect { ui.publishSidebarStyle(style) }
    var enabled by remember { mutableStateOf(ui.available()) }
    LaunchedEffect(ui) {
        while (true) { enabled = ui.available(); delay(500) }
    }
    if (enabled) {
        val navigator = ui.navigator(currentComposer)
        // Salt's back stack is snapshot state, so selection follows native back/forward.
        val route = remember(navigator) { navigator.javaClass.getMethod("getNavBackStack") }
        val selected = (route.invoke(navigator) as List<*>).lastOrNull()?.let {
            if (it.javaClass.name == SaltNativeUi.MOD_ROUTE) ui.platform(it) else null
        }
        AccountPlatform.entries.forEach { platform ->
            if(ui.sidebarVisible(platform.name)) {
            NativeRow(ui, name(platform), selected == platform, true, { ui.open(platform) }) {
                PlatformIcon(ui, platform)
            }
            }
        }
    }
}

private fun name(platform: AccountPlatform) = platform.label()

@Composable
private fun NativeText(ui: SaltNativeUi, text: String, secondary: Boolean = false, modifier: Modifier = Modifier, heading: Boolean = false,
                       maxLines: Int = Int.MAX_VALUE, minLines: Int = 1) {
    val palette = ui.palette(currentComposer)
    var style: TextStyle = (if (secondary) palette.sub() else palette.main()).copy(
        // Host getters return packed Compose colors, not 32-bit ARGB values accepted by Color(Long).
        color = Color((if (secondary) palette.secondary() else palette.text()).toULong()))
    if (heading) style = style.copy(fontSize = 24.sp, fontWeight = FontWeight.Medium)
    ui.text(text, modifier, style, maxLines, minLines, currentComposer)
}

@Composable
private fun NativeRow(ui: SaltNativeUi, title: String, selected: Boolean = false, enabled: Boolean = true,
                      click: () -> Unit, icon: @Composable BoxScope.() -> Unit = {}) {
    ui.row(title, selected, Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = click), icon, currentComposer)
}

private data class NativeButton(val title: String, val selected: Boolean = false, val enabled: Boolean = true, val click: () -> Unit)

@Composable
private fun NativeButtons(ui: SaltNativeUi, buttons: List<NativeButton>) {
    val palette = ui.palette(currentComposer)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        buttons.forEach { button ->
            // Navigation rows reserve a leading icon slot; tabs must center against their full width.
            Box(Modifier.weight(1f).heightIn(min = 40.dp).clip(palette.shape())
                .background(if (button.selected) Color(palette.background().toULong()).copy(alpha = 0.65f) else Color.Transparent)
                .clickable(enabled = button.enabled, role = Role.Tab, onClick = button.click)
                .semantics { selected = button.selected }, contentAlignment = Alignment.Center) {
                if (button.selected) Box(Modifier.align(Alignment.CenterStart).padding(start = 4.dp)
                    .width(3.dp).height(16.dp).clip(CircleShape).background(Color(palette.accent().toULong())))
                ui.text(button.title, Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    palette.main().copy(color = Color((if (button.enabled) palette.text() else palette.secondary()).toULong()),
                        textAlign = TextAlign.Center), currentComposer)
            }
        }
    }
}

@Composable
private fun PageButton(ui: SaltNativeUi,label: String,enabled: Boolean,click: () -> Unit) {
    val palette=ui.palette(currentComposer)
    Box(Modifier.fillMaxWidth().heightIn(min=40.dp).clip(palette.shape())
        .clickable(enabled=enabled,role=Role.Button,onClick=click),contentAlignment=Alignment.Center) {
        ui.text(label,Modifier.padding(horizontal=12.dp,vertical=10.dp),palette.main().copy(
            color=Color((if(enabled) palette.text() else palette.secondary()).toULong()).copy(alpha=if(enabled) 1f else 0.38f),
            textAlign=TextAlign.Center),currentComposer)
    }
}

@Composable
private fun decodedThumbnail(ui: SaltNativeUi, png: ByteArray?): SaltNativeUi.Thumbnail? {
    if (png == null) return null
    var image by remember(ui,png) { mutableStateOf<SaltNativeUi.Thumbnail?>(null) }
    LaunchedEffect(ui,png) {
        var owned: SaltNativeUi.Thumbnail?=null
        try {
            withContext(Dispatchers.Default) {
                // Retain ownership even if cancellation wins the return to the UI dispatcher.
                owned=try {ui.thumbnail(png)} catch (_: Exception) {null}
            }
            image=owned
            awaitCancellation()
        } finally {
            image=null
            owned?.close()
        }
    }
    return image
}

@Composable
private fun Cover(ui: SaltNativeUi, styles: CatalogStyles, token: String, platform: AccountPlatform, mode: CoverMode, card: Boolean = false, stats: Map<*,*>? = null, audio: Boolean = false) {
    var png by remember(ui,token) { mutableStateOf(ui.cover(token)) }
    if (png == null) LaunchedEffect(ui, token) {
        var attempts=0
        while (png == null) {
            delay(if(attempts++<10) 100 else 500)
            png = ui.cover(token)
        }
    }
    val thumbnail = decodedThumbnail(ui,png)
    val ratio=if(platform==AccountPlatform.BILIBILI && !audio) 16f/9f else 1f
    val frame=if(card) Modifier.fillMaxWidth().aspectRatio(if(mode==CoverMode.FIT) ratio else 1f)
        else Modifier.width(coverWidth(platform,mode,audio)).height(48.dp)
    Box(frame.clip(styles.palette.shape()).semantics { if(card) contentDescription="\u5361\u7247\u5c01\u9762" }, contentAlignment = Alignment.Center) {
        if (thumbnail == null) styles.text(ui, "\u97f3\u4e50", true)
        else Image(thumbnail.bitmap(), "\u5c01\u9762", Modifier.fillMaxSize(), contentScale = if(mode==CoverMode.FIT) ContentScale.Fit else ContentScale.Crop,
            alignment=when(mode) { CoverMode.LEFT -> Alignment.CenterStart; CoverMode.RIGHT -> Alignment.CenterEnd; else -> Alignment.Center })
        if(card && stats!=null) Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Transparent,Color.Black.copy(alpha=0.72f))))
            .padding(start=8.dp,end=8.dp,top=18.dp,bottom=6.dp),verticalAlignment=Alignment.CenterVertically) {
            val style=styles.overlay
            if(platform==AccountPlatform.BILIBILI)ui.text((stats["playCount"] as? String) ?: "--",Modifier.weight(1f).semantics {contentDescription="\u5c01\u9762\u64ad\u653e\u91cf"},style,1,1,currentComposer)
            else Spacer(Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            ui.text((stats["duration"] as? String) ?: "--:--",Modifier.semantics {contentDescription="\u5c01\u9762\u65f6\u957f"},style,1,1,currentComposer)
        }
    }
}

// Salt's 48px search asset has a 3px outline, equivalent to 1.25dp in its 20dp toolbar slot.
private const val BUTTON_ICON_STROKE = 1.25f

private enum class HeaderGlyph { SEARCH, ACCOUNT, PLAY, SORT, REFRESH, LAYOUT, BACK, CLOSE, DISCOVER, FAVORITES, SUBSCRIPTIONS, ALBUMS }

@Composable
private fun HeaderIcon(ui: SaltNativeUi, label: String, glyph: HeaderGlyph, active: Boolean? = null, click: () -> Unit) {
    val palette = ui.palette(currentComposer)
    val modifier = Modifier.semantics { contentDescription = label; if(active!=null) selected=active }
        .then(if(active==true) Modifier.clip(palette.shape()).background(Color(palette.background().toULong()).copy(alpha=0.65f)) else Modifier)
    val content: @Composable () -> Unit = {
        if(ui.nativeToolbarAvailable() && glyph in listOf(HeaderGlyph.SEARCH,HeaderGlyph.SORT)) {
            Box(Modifier.semantics { contentDescription=label+"\u5b98\u65b9\u56fe\u6807" }) {ui.toolbarIcon(glyph==HeaderGlyph.SORT,currentComposer)}
        } else HeaderGlyphContent(ui,label,glyph)
    }
    if(ui.nativeToolbarAvailable()) ui.toolbarButton(label,modifier,click,content,currentComposer)
    else Box(modifier.size(36.dp).clip(palette.shape()).clickable(role=Role.Button,onClick=click),contentAlignment=Alignment.Center) {content()}
}

@Composable
private fun HeaderGlyphContent(ui: SaltNativeUi, label: String, glyph: HeaderGlyph) {
    val color = Color(ui.palette(currentComposer).text().toULong())
    val play = remember { PathParser().parsePathString("M 7 3 L 21 12 L 7 21 Z").toPath() }
    val draw: (DrawScope) -> Unit = { scope -> with(scope) {
        val line = BUTTON_ICON_STROKE.dp.toPx()
        val center = Offset(size.width * 0.43f, size.height * 0.43f)
        when (glyph) {
        HeaderGlyph.SEARCH -> {
            drawCircle(color, size.width * 0.25f, center, style = Stroke(line))
            drawLine(color, Offset(size.width * 0.62f, size.height * 0.62f), Offset(size.width * 0.88f, size.height * 0.88f), line)
        }
        HeaderGlyph.ACCOUNT -> {
            drawCircle(color, size.width * 0.16f, Offset(size.width / 2, size.height * 0.3f), style = Stroke(line))
            drawArc(color, 180f, 180f, false, Offset(size.width * 0.15f, size.height * 0.55f), Size(size.width * 0.7f, size.height * 0.7f), style = Stroke(line))
        }
        HeaderGlyph.PLAY -> scale(size.width / 24f, size.height / 24f, Offset.Zero) { drawPath(play, color) }
        HeaderGlyph.SORT -> {
            for (i in 0..2) {
                val y = size.height * (0.23f + i * 0.27f)
                drawLine(color, Offset(size.width * 0.1f, y), Offset(size.width * (0.58f - i * 0.12f), y), line)
            }
            drawLine(color, Offset(size.width * 0.78f, size.height * 0.15f), Offset(size.width * 0.78f, size.height * 0.85f), line)
            drawLine(color, Offset(size.width * 0.61f, size.height * 0.66f), Offset(size.width * 0.78f, size.height * 0.85f), line)
            drawLine(color, Offset(size.width * 0.95f, size.height * 0.66f), Offset(size.width * 0.78f, size.height * 0.85f), line)
        }
        HeaderGlyph.BACK -> {
            drawLine(color,Offset(size.width*0.85f,size.height*0.5f),Offset(size.width*0.15f,size.height*0.5f),line)
            drawLine(color,Offset(size.width*0.15f,size.height*0.5f),Offset(size.width*0.5f,size.height*0.15f),line)
            drawLine(color,Offset(size.width*0.15f,size.height*0.5f),Offset(size.width*0.5f,size.height*0.85f),line)
        }
        HeaderGlyph.CLOSE -> {
            drawLine(color,Offset(size.width*0.25f,size.height*0.25f),Offset(size.width*0.75f,size.height*0.75f),line)
            drawLine(color,Offset(size.width*0.75f,size.height*0.25f),Offset(size.width*0.25f,size.height*0.75f),line)
        }
        HeaderGlyph.LAYOUT -> {
            for(x in 0..1) for(y in 0..1) drawRect(color,Offset(size.width*(0.1f+x*0.5f),size.height*(0.1f+y*0.5f)),Size(size.width*0.3f,size.height*0.3f),style=Stroke(line))
        }
        HeaderGlyph.REFRESH -> {
            drawArc(color, 40f, 285f, false, Offset(size.width * 0.16f, size.height * 0.16f), Size(size.width * 0.68f, size.height * 0.68f), style = Stroke(line))
            drawLine(color, Offset(size.width * 0.79f, size.height * 0.13f), Offset(size.width * 0.79f, size.height * 0.36f), line)
            drawLine(color, Offset(size.width * 0.57f, size.height * 0.36f), Offset(size.width * 0.79f, size.height * 0.36f), line)
        }
        HeaderGlyph.DISCOVER -> {
            drawCircle(color,size.width*0.4f,style=Stroke(line))
            val compass=PathParser().parsePathString("M 15 5 L 12 12 L 5 15 L 8 8 Z").toPath()
            scale(size.width/20f,size.height/20f,Offset.Zero) {drawPath(compass,color,style=Stroke(BUTTON_ICON_STROKE))}
        }
        HeaderGlyph.FAVORITES -> {
            val heart=PathParser().parsePathString("M 10 17 L 3 10 C -2 4 5 -1 10 5 C 15 -1 22 4 17 10 Z").toPath()
            scale(size.width/20f,size.height/20f,Offset.Zero) {drawPath(heart,color,style=Stroke(BUTTON_ICON_STROKE))}
        }
        HeaderGlyph.SUBSCRIPTIONS -> {
            val bookmark=PathParser().parsePathString("M 5 3 L 15 3 L 15 18 L 10 14 L 5 18 Z").toPath()
            scale(size.width/20f,size.height/20f,Offset.Zero) {drawPath(bookmark,color,style=Stroke(BUTTON_ICON_STROKE))}
        }
        HeaderGlyph.ALBUMS -> {
            drawCircle(color,size.width*0.4f,style=Stroke(line))
            drawCircle(color,size.width*0.12f,style=Stroke(line))
        }
        }
    } }
    ui.canvas(Modifier.size(20.dp).semantics {contentDescription=label+"\u56fe\u6807"}, draw, currentComposer)
}

@Composable
private fun MenuIcon(ui: SaltNativeUi, label: String, vector: String) {
    val color = Color(ui.palette(currentComposer).text().toULong())
    val path = remember(vector) { PathParser().parsePathString(vector).toPath() }
    val draw: (DrawScope) -> Unit = { scope -> with(scope) {
        scale(size.width / 24f, size.height / 24f, Offset.Zero) { drawPath(path,color,style=Stroke(BUTTON_ICON_STROKE * 24f / 20f)) }
    } }
    ui.canvas(Modifier.size(20.dp).semantics { contentDescription = label }, draw, currentComposer)
}

@Composable
private fun AccountMenuIcon(ui: SaltNativeUi, logout: Boolean) {
    MenuIcon(ui, if(logout) "\u9000\u51fa\u767b\u5f55\u56fe\u6807" else "\u5207\u6362\u8d26\u6237\u56fe\u6807",
        if(logout) "M 10 4 L 4 4 L 4 20 L 10 20 M 9 12 L 21 12 M 17 8 L 21 12 L 17 16"
        else "M 3 7 L 20 7 L 16 3 M 20 17 L 3 17 L 7 21")
}

private fun sortVector(sort: Catalog.Sort) = when(sort) {
    Catalog.Sort.DEFAULT -> "M 4 6 L 20 6 M 4 12 L 16 12 M 4 18 L 12 18"
    Catalog.Sort.REVERSE -> "M 7 3 L 7 21 L 3 17 M 7 21 L 11 17 M 17 21 L 17 3 L 13 7 M 17 3 L 21 7"
    Catalog.Sort.TITLE -> "M 4 7 L 4 4 L 20 4 L 20 7 M 12 4 L 12 20 M 8 20 L 16 20"
    Catalog.Sort.ARTIST -> "M 16 7 A 4 4 0 1 1 8 7 A 4 4 0 1 1 16 7 M 4 21 L 4 19 A 8 6 0 0 1 20 19 L 20 21"
    Catalog.Sort.DURATION -> "M 21 12 A 9 9 0 1 1 3 12 A 9 9 0 1 1 21 12 M 12 6 L 12 12 L 16 15"
    Catalog.Sort.PLAY_COUNT -> "M 4 20 L 4 13 M 10 20 L 10 9 M 16 20 L 16 4 M 3 21 L 21 21"
}

@Composable
private fun AccountHeader(ui: SaltNativeUi, platform: AccountPlatform, login: AccountLoginController.Snapshot?, action: (() -> Unit) -> Unit,
                          memory: PageMemory, narrow: Boolean, catalog: Map<String,Any>?, enabled: Boolean) {
    var menu by remember(platform, login?.revision(), login?.phase()) { mutableStateOf(false) }
    val loggedIn = login?.phase() == AccountLoginController.Phase.LOGGED_IN
    val accountMenu = loggedIn || loginNeedsRecovery(login)
    var png by remember(platform, login?.revision()) { mutableStateOf<ByteArray?>(null) }
    LaunchedEffect(ui, platform, login?.revision(), loggedIn) {
        if (loggedIn) while (true) { png = ui.avatar(platform, login.revision()); if (png != null) break; delay(350) }
    }
    val image = decodedThumbnail(ui,png)
    val palette = ui.palette(currentComposer)
    val menuOffset = with(LocalDensity.current) { 44.dp.roundToPx() }
    Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal=12.dp).semantics {contentDescription="\u5728\u7ebf\u9875\u9762\u6807\u9898\u680f"},
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement=Arrangement.spacedBy(4.dp)) {
        if(!memory.searching || !narrow) NativeText(ui, name(platform), modifier = Modifier.weight(1f).padding(start=4.dp), heading = true,maxLines=1)
        else Spacer(Modifier.weight(1f))
        if(!memory.searching || !narrow) {
            listOf(Triple(Catalog.View.DISCOVER,"\u53d1\u73b0",HeaderGlyph.DISCOVER),
                Triple(Catalog.View.MINE,if(platform==AccountPlatform.APPLEMUSIC) "专辑" else "\u6536\u85cf",HeaderGlyph.FAVORITES),Triple(Catalog.View.SAVED,if(platform==AccountPlatform.APPLEMUSIC) "歌单" else "\u8ba2\u9605",HeaderGlyph.SUBSCRIPTIONS)).forEach { (destination,label,glyph) ->
                HeaderIcon(ui,label,glyph,memory.view==destination) {
                    action {ui.desk().browse(platform,destination);memory.view=destination;memory.localSearch=false;memory.localText=""}
                }
            }
            if(platform==AccountPlatform.NETEASE) HeaderIcon(ui,"收藏专辑",HeaderGlyph.ALBUMS,memory.view==Catalog.View.ALBUMS) {
                action {ui.desk().browse(platform,Catalog.View.ALBUMS);memory.view=Catalog.View.ALBUMS;memory.localSearch=false;memory.localText=""}
            }
            Spacer(Modifier.padding(horizontal=4.dp).width(1.dp).height(16.dp).background(Color(palette.secondary().toULong()).copy(alpha=0.18f)))
        }
        if(enabled && (catalog?.get("view") as? String).orEmpty().isNotEmpty()) {
            HeaderIcon(ui,if((catalog?.get("error") as? String).orEmpty().isEmpty()) "\u5237\u65b0\u5f53\u524d\u5217\u8868" else "\u91cd\u8bd5\u5f53\u524d\u5217\u8868",HeaderGlyph.REFRESH) {
                action {ui.desk().reload()}
            }
        }
        val searchLabel = "\u641c\u7d22" + if(platform == AccountPlatform.BILIBILI) "B\u7ad9" else platform.label()
        SearchControl(ui,memory.searchField,memory.searching,{memory.searching=it},label=searchLabel) { keyword ->
            action {ui.desk().search(platform,keyword);memory.view=Catalog.View.SEARCH;memory.localSearch=false;memory.localText=""}
        }
        Box {
            if (loggedIn && image != null) {
                val content: @Composable () -> Unit = { Image(image.bitmap(),null,Modifier.requiredSize(28.dp).clip(CircleShape),contentScale=ContentScale.Crop) }
                if(ui.nativeToolbarAvailable()) ui.toolbarButton("\u8d26\u53f7\u83dc\u5355",Modifier.semantics {contentDescription="\u8d26\u53f7\u83dc\u5355"},{menu=!menu},content,currentComposer)
                else Box(Modifier.size(36.dp).clickable(role=Role.Button) {menu=!menu}.semantics {contentDescription="\u8d26\u53f7\u83dc\u5355"},contentAlignment=Alignment.Center) {content()}
            } else HeaderIcon(ui, if (accountMenu) "\u8d26\u53f7\u83dc\u5355" else "\u767b\u5f55\u8d26\u53f7", HeaderGlyph.ACCOUNT) {
                if (accountMenu) menu = !menu else action { ui.desk().action(platform, NativeDesk.Action.LOGIN) }
            }
            if (menu && accountMenu) Popup(alignment = Alignment.TopEnd, offset = IntOffset(0, menuOffset), onDismissRequest = { menu = false },
                properties = PopupProperties(focusable = true)) {
                Column(Modifier.semantics {contentDescription="账号操作菜单"}.width(200.dp).background(Color(palette.pageBackground().toULong()).copy(alpha = 1f), palette.shape())
                    .border(1.dp, Color(palette.secondary().toULong()).copy(alpha = 0.3f), palette.shape()).padding(8.dp)) {
                    val nickname = if(loggedIn) login?.profile()?.name().orEmpty() else ""
                    if (nickname.isNotEmpty()) NativeText(ui, nickname, modifier = Modifier.padding(8.dp))
                    if(loggedIn) NativeRow(ui, "\u5207\u6362\u8d26\u6237", click = { menu = false; action { ui.desk().action(platform, NativeDesk.Action.SWITCH_ACCOUNT) } }) { AccountMenuIcon(ui,false) }
                    else NativeRow(ui, "重新登录", click = { menu = false; action { ui.desk().action(platform, NativeDesk.Action.LOGIN) } })
                    if(platform==AccountPlatform.NETEASE || platform==AccountPlatform.QQMUSIC) NativeRow(ui,"填写 Cookie 登录",click={menu=false;memory.cookieLogin=true})
                    NativeRow(ui, "\u9000\u51fa\u767b\u5f55", click = { menu = false; action { ui.desk().action(platform, NativeDesk.Action.LOGOUT) } }) { AccountMenuIcon(ui,true) }
                }
            }
        }
    }
}

private fun loginNeedsRecovery(login: AccountLoginController.Snapshot?) = login?.phase() in listOf(
    AccountLoginController.Phase.ERROR, AccountLoginController.Phase.EXPIRED, AccountLoginController.Phase.VERIFICATION_REQUIRED)

private fun TextFieldState.replace(text: String) { edit { replace(0,length,text) } }

@Composable
private fun SearchControl(ui: SaltNativeUi, state: TextFieldState, expanded: Boolean, expand: (Boolean) -> Unit,
                          inside: Boolean = false, label: String, submit: (String) -> Unit) {
    val close = { state.replace(""); expand(false) }
    AnimatedContent(expanded,contentAlignment=Alignment.CenterEnd,
        transitionSpec={if(ui.nativeSearchAvailable()) ui.searchTransition(this) else fadeIn() togetherWith fadeOut()}) { open ->
        if(!open) HeaderIcon(ui,label,HeaderGlyph.SEARCH) {expand(true)}
        else Row(Modifier.width(184.dp).height(36.dp).onPreviewKeyEvent {
            if(it.key==Key.Escape && it.type==KeyEventType.KeyDown) {close();true} else false
        },verticalAlignment=Alignment.CenterVertically) {
            SearchInput(ui,state,inside,Modifier.weight(1f),label,expanded,submit)
            Spacer(Modifier.width(8.dp))
            val description="\u5173\u95ed"+label
            if(ui.nativeSearchAvailable()) Box(Modifier.semantics(mergeDescendants=true) {
                contentDescription=description
                onClick {close();true}
            }) {
                ui.searchClose(close,currentComposer)
            }
            else HeaderIcon(ui,description,HeaderGlyph.CLOSE,click=close)
        }
    }
}

@Composable
private fun SearchInput(ui: SaltNativeUi, state: TextFieldState, inside: Boolean, modifier: Modifier,
                        label: String, active: Boolean, submit: (String) -> Unit) {
    val focus = remember { FocusRequester() }
    val palette = ui.palette(currentComposer)
    val search = {
        val keyword=state.text.toString().trim()
        if(active && (inside || keyword.isNotBlank()) && keyword.length<=100 && keyword.none {it.isISOControl()}) submit(keyword)
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
    if(ui.nativeSearchAvailable()) {
        val hasText=remember(state) {derivedStateOf {state.text.isNotEmpty()}}
        val decorator=remember(ui,state,focus) {ui.searchDecorator(state,hasText,focus)}
        BasicTextField(state=state,modifier=modifier.height(36.dp).focusRequester(focus).semantics {
                contentDescription=if(inside) "\u5408\u96c6\u5185\u641c\u7d22\u8f93\u5165" else label.removePrefix("\u641c\u7d22")+"\u641c\u7d22\u8f93\u5165"
            },inputTransformation=InputTransformation {
                if(length>100 || asCharSequence().any {it.isISOControl()}) revertAllChanges()
            },textStyle=palette.main().copy(color=Color(palette.text().toULong())),lineLimits=TextFieldLineLimits.SingleLine,
            keyboardOptions=KeyboardOptions(imeAction=ImeAction.Search),onKeyboardAction={search()},
            cursorBrush=SolidColor(Color(palette.text().toULong())),decorator=decorator)
    } else {
        val keyword=state.text.toString()
        BasicTextField(value = keyword, onValueChange = { if (it.length <= 100 && it.none { c -> c.isISOControl() }) state.replace(it) },
            modifier = modifier.height(36.dp).border(1.dp, Color(palette.secondary().toULong()).copy(alpha = 0.3f), palette.shape())
                .padding(horizontal=8.dp).focusRequester(focus).semantics { contentDescription = if(inside) "\u5408\u96c6\u5185\u641c\u7d22\u8f93\u5165" else label.removePrefix("\u641c\u7d22") + "\u641c\u7d22\u8f93\u5165" },
            textStyle = palette.main().copy(color = Color(palette.text().toULong())), singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { search() }),
            cursorBrush = SolidColor(Color(palette.accent().toULong())), decorationBox = { field ->
                Box(Modifier.fillMaxHeight(),contentAlignment=Alignment.CenterStart) { if (keyword.isEmpty()) NativeText(ui, if(inside) "\u5408\u96c6\u5185\u641c\u7d22" else "\u641c\u7d22 " + label.removePrefix("\u641c\u7d22"), true); field() }
            })
    }
}

private enum class ListLayout { SINGLE, DOUBLE, CARDS }

@Composable
private fun CookieLoginForm(ui: SaltNativeUi,platform: AccountPlatform,close: () -> Unit) {
    var cookie by remember(ui,platform) { mutableStateOf("") }
    var message by remember {mutableStateOf("")}
    val palette=ui.palette(currentComposer)
    val focus=remember {FocusRequester()}
    LaunchedEffect(focus) {focus.requestFocus()}
    DisposableEffect(ui,platform) {onDispose {cookie=""}}
    val submit={
        val input=cookie
        cookie=""
        try {ui.desk().loginCookie(platform,input);close()}
        catch(error: Exception) {message=io.github.yghfv.saltneri.plugin.auth.CookieLogin.inputDiagnostic(platform,error)}
    }
    Column(Modifier.fillMaxWidth().padding(8.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
        NativeText(ui,"填写 Cookie 登录 · "+platform.label(),heading=true)
        NativeText(ui,if(platform==AccountPlatform.NETEASE) "粘贴网易云已登录页面的 Cookie（包含 MUSIC_U）。"
            else "粘贴 QQ 音乐已登录页面的 Cookie（包含音乐密钥和 uin）。",true)
        BasicTextField(value=cookie,onValueChange={
            if(io.github.yghfv.saltneri.plugin.auth.CookieLogin.acceptsInput(it)) {cookie=it;message=""}
            else {cookie="";message="请粘贴 Cookie 请求头，长度最多 8192 字符，不支持非 ASCII 字符。"}
        },modifier=Modifier.fillMaxWidth().heightIn(min=44.dp).border(1.dp,Color(palette.secondary().toULong()).copy(alpha=0.35f),palette.shape())
            .padding(10.dp).focusRequester(focus).semantics {contentDescription="Cookie 登录输入"},
            textStyle=palette.main().copy(color=Color(palette.text().toULong())),singleLine=true,
            visualTransformation=PasswordVisualTransformation(),
            keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Password,imeAction=ImeAction.Done),
            keyboardActions=KeyboardActions(onDone={if(cookie.isNotBlank())submit()}),
            cursorBrush=SolidColor(Color(palette.accent().toULong())),
            decorationBox={field->Box {if(cookie.isEmpty())NativeText(ui,"Cookie: name=value; ...",true);field()}})
        if(message.isNotEmpty())NativeText(ui,message,true)
        NativeButtons(ui,listOf(NativeButton("验证并登录",enabled=cookie.isNotBlank()){submit()},
            NativeButton("取消"){cookie="";close()}))
    }
}

private class PageMemory(val platform: AccountPlatform, layout: String, home: Catalog.View) {
    var cookieLogin by mutableStateOf(false)
    var layout by mutableStateOf(ListLayout.valueOf(layout))
    var view by mutableStateOf(home)
    var selectedRow by mutableStateOf("")
    var searching by mutableStateOf(false)
    val searchField = TextFieldState()
    var localSearch by mutableStateOf(false)
    val localField = TextFieldState()
    var localText: String
        get()=localField.text.toString()
        set(value) {localField.replace(value)}
    val list = LazyListState()
    var location: List<Any?>? = null
}

@Composable
private fun CatalogTitle(ui: SaltNativeUi, platform: AccountPlatform, title: String, count: Long, action: (() -> Unit) -> Unit,
                         memory: PageMemory, selectedSort: String, back: Boolean, folder: Boolean, author: Boolean, sortAuthor: Boolean, canPlayAll: Boolean) {
    val goBack={action {ui.desk().back(platform);memory.localSearch=false;memory.localText=""}}
    val tools: @Composable () -> Unit = {
        Row(verticalAlignment=Alignment.CenterVertically) {
            if(folder) {
                SearchControl(ui,memory.localField,memory.localSearch,{memory.localSearch=it},true,"\u641c\u7d22\u5408\u96c6") { keyword -> action {ui.desk().filter(keyword)} }
            }
            if(canPlayAll) HeaderIcon(ui,"\u5168\u90e8\u64ad\u653e",HeaderGlyph.PLAY) {action {ui.desk().playPlaylist()}}
            LayoutSwitch(ui,memory,action)
            if(folder || sortAuthor) SortMenu(ui,platform,selectedSort,sortAuthor,action)
        }
    }
    if(back && ui.nativeSecondaryHeaderAvailable()) {
        val nativeBack: @Composable () -> Unit = {
            ui.secondaryBack(goBack,Modifier.semantics {contentDescription="\u8fd4\u56de\u5217\u8868"},currentComposer)
        }
        ui.secondaryHeader(title,if(count>=0) "($count)" else null,
            Modifier.fillMaxWidth().semantics {contentDescription="\u539f\u751f\u4e8c\u7ea7\u9875\u6807\u9898\u680f"},nativeBack,tools,currentComposer)
        return
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment=Alignment.CenterVertically) {
        if(back) HeaderIcon(ui,"\u8fd4\u56de\u5217\u8868",HeaderGlyph.BACK,click=goBack)
        NativeText(ui, title + if(count>=0) " ($count)" else "", modifier=Modifier.weight(if(memory.localSearch && folder) 0.6f else 1f),maxLines=1)
        tools()
    }
}

@Composable
private fun SortMenu(ui: SaltNativeUi, platform: AccountPlatform, selectedSort: String, author: Boolean, action: (() -> Unit) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val palette=ui.palette(currentComposer)
    val offset=with(LocalDensity.current) { 40.dp.roundToPx() }
    Box {
        HeaderIcon(ui,"\u6392\u5e8f",HeaderGlyph.SORT) { menu=!menu }
        if(menu) Popup(alignment=Alignment.TopEnd,offset=IntOffset(0,offset),onDismissRequest={menu=false},properties=PopupProperties(focusable=true)) {
            Column(Modifier.width(220.dp).background(Color(palette.pageBackground().toULong()).copy(alpha=1f),palette.shape()).padding(8.dp)) {
                val sorts = if(author) listOf(Catalog.Sort.PLAY_COUNT to "\u64ad\u653e\u91cf",Catalog.Sort.DEFAULT to "\u6700\u65b0",Catalog.Sort.REVERSE to "\u9006\u5411\u6392\u5e8f")
                    else listOf(Catalog.Sort.DEFAULT to "\u9ed8\u8ba4\u987a\u5e8f",Catalog.Sort.REVERSE to "\u5012\u5e8f",Catalog.Sort.TITLE to "\u6807\u9898",Catalog.Sort.ARTIST to "\u4f5c\u8005",Catalog.Sort.DURATION to "\u65f6\u957f") +
                        if (platform == AccountPlatform.BILIBILI) listOf(Catalog.Sort.PLAY_COUNT to "\u64ad\u653e\u91cf") else emptyList()
                sorts.forEach { (sort,label) ->
                    Row(Modifier.fillMaxWidth().clip(palette.shape())
                        .background(if(selectedSort==sort.name) Color(palette.background().toULong()) else Color.Transparent)
                        .clickable {menu=false;action {ui.desk().sort(sort)}}.semantics {selected=selectedSort==sort.name}
                        .padding(horizontal=8.dp,vertical=10.dp),verticalAlignment=Alignment.CenterVertically) {
                        if(selectedSort==sort.name) MenuIcon(ui,"\u5df2\u9009\u62e9"+label,"M 4 12 L 9 17 L 20 6") else Spacer(Modifier.width(20.dp))
                        Spacer(Modifier.width(6.dp))
                        MenuIcon(ui,label+"\u56fe\u6807",sortVector(sort))
                        Spacer(Modifier.width(12.dp))
                        NativeText(ui,label)
                    }
                }
            }
        }
    }
}

@Composable
private fun LayoutSwitch(ui: SaltNativeUi,memory: PageMemory,action: (() -> Unit) -> Unit) {
    val label=when(memory.layout) {ListLayout.SINGLE->"\u5355\u5217\u5217\u8868";ListLayout.DOUBLE->"\u53cc\u5217\u5217\u8868";ListLayout.CARDS->"\u5361\u7247\u5217\u8868"}
    Box(Modifier.semantics {stateDescription=label}) {
        HeaderIcon(ui,"\u5207\u6362\u5217\u8868",HeaderGlyph.LAYOUT) {
            action {
                val next=when(memory.layout) {ListLayout.SINGLE->ListLayout.DOUBLE;ListLayout.DOUBLE->ListLayout.CARDS;ListLayout.CARDS->ListLayout.SINGLE}
                ui.desk().layout(memory.platform,next.name);memory.layout=next
            }
        }
    }
}

// The same cell modifiers and cover inset are shared by headers and rows.
private fun RowScope.primaryCell() = Modifier.weight(1f).padding(start=12.dp,end=8.dp)
private fun RowScope.middleCell() = Modifier.weight(0.65f).padding(horizontal=8.dp)
private fun coverWidth(platform: AccountPlatform, mode: CoverMode, audio: Boolean = false) = if(mode==CoverMode.FIT && platform==AccountPlatform.BILIBILI && !audio) (48f*16f/9f).dp else 48.dp

// All visible cells use the host theme read by OnlinePage in this composition.
private class CatalogStyles(val palette: SaltNativeUi.Palette) {
    private val main = palette.main().copy(color = Color(palette.text().toULong()))
    private val sub = palette.sub().copy(color = Color(palette.secondary().toULong()))
    val author = palette.sub().copy(color = Color(palette.accent().toULong()))
    val overlay = palette.sub().copy(color = Color.White)

    @Composable
    fun text(ui: SaltNativeUi, text: String, secondary: Boolean = false, modifier: Modifier = Modifier,
             maxLines: Int = Int.MAX_VALUE, minLines: Int = 1) {
        ui.text(text, modifier, if (secondary) sub else main, maxLines, minLines, currentComposer)
    }
}

@Composable
private fun TrackStats(ui: SaltNativeUi,styles: CatalogStyles,row: Map<*,*>,modifier: Modifier=Modifier) {
    Column(modifier,verticalArrangement=Arrangement.spacedBy(4.dp)) {
        styles.text(ui,(row["playCount"] as? String) ?: "--",true,Modifier.height(20.dp),maxLines=1)
        styles.text(ui,(row["duration"] as? String) ?: "--:--",true,Modifier.height(20.dp),maxLines=1)
    }
}

@Composable
private fun CatalogRow(ui: SaltNativeUi,styles: CatalogStyles,platform: AccountPlatform,row: Map<*,*>,memory: PageMemory,card: Boolean,compact: Boolean,mode: CoverMode,middleLabel: String,action: (() -> Unit) -> Unit) {
    val palette=styles.palette
    val token=row["token"] as String
    val track=row["kind"]=="TRACK"
    val audio=row["audio"]==true
    var menu by remember(platform,token) {mutableStateOf(false)}
    val middle=if(middleLabel=="\u66f4\u65b0\u65f6\u95f4" || middleLabel=="\u53d1\u5e03\u65e5\u671f") (row["updated"] as? String).orEmpty() else (row["collection"] as? String).orEmpty()
    val count=(row["count"] as? Number)?.toLong() ?: -1
    val name = row["title"] as String
    val title = if (!track && count >= 0) "$name ($count)" else name
    val click={action {if(track) memory.selectedRow=token else {ui.desk().choose(token);memory.localSearch=false;memory.localText=""}}}
    val modifier=Modifier.fillMaxWidth().clip(palette.shape())
        .background(if(memory.selectedRow==token) Color(palette.background().toULong()).copy(alpha=0.65f) else Color.Transparent)
        .onPointerEvent(PointerEventType.Press) { event ->
            if(row["enabled"]==true && ui.nativeContextMenuAvailable() && event.buttons.isSecondaryPressed) {
                event.changes.forEach {it.consume()}
                memory.selectedRow=token; menu=true
            } else if (track && row["enabled"]==true) {
                ui.desk().prepareRow(token)
            }
        }
        .combinedClickable(enabled=row["enabled"]==true,onDoubleClick=if(track) ({action {ui.desk().playRow(token);memory.selectedRow=token}}) else null,onClick=click)
        .padding(vertical=6.dp)
    val author: @Composable () -> Unit = {
        val label=row["subtitle"] as String
        if(row["author"]==true && label.isNotBlank()) ui.text(label,
            Modifier.height(20.dp).clickable {action {ui.desk().author(token);memory.localSearch=false;memory.localText=""}}
                .semantics {contentDescription="\u4f5c\u8005\u4e3b\u9875"},
            styles.author,1,1,currentComposer)
        else styles.text(ui,label,true,Modifier.height(20.dp),maxLines=1)
    }
    if(card) Column(modifier,verticalArrangement=Arrangement.spacedBy(6.dp)) {
        Cover(ui,styles,token,platform,mode,true,if(track) row else null,audio)
        styles.text(ui,title,modifier=Modifier.fillMaxWidth(),maxLines=2,minLines=2)
        author()
        if(track && middleLabel.isNotEmpty() && middle.isNotBlank()) styles.text(ui,middle,true,maxLines=1)
    } else Row(modifier,verticalAlignment=Alignment.CenterVertically) {
        Cover(ui,styles,token,platform,mode,false,null,audio)
        Column(primaryCell(),verticalArrangement=Arrangement.spacedBy(4.dp)) {
            styles.text(ui,title,modifier=Modifier.fillMaxWidth().height(20.dp),maxLines=1)
            author()
            if(track && compact && middleLabel.isNotEmpty() && middle.isNotBlank()) styles.text(ui,middle,true)
        }
        if(track && !compact && middleLabel.isNotEmpty()) styles.text(ui,middle,true,middleCell())
        if(track) TrackStats(ui,styles,row,Modifier.width(80.dp))
    }
    if(menu && row["enabled"]==true) {
        var playlists by remember(token) { mutableStateOf(ui.desk().savedPlaylists()) }
        var favorites by remember(token) { mutableStateOf(ui.desk().platformPlaylists(token)) }
        LaunchedEffect(token) {
            if(track) ui.desk().loadSavedPlaylists()
            if(row["album"]!=true) ui.desk().loadPlatformPlaylists(token)
            while(true) {
                if(track) playlists=ui.desk().savedPlaylists()
                if(row["album"]!=true) favorites=ui.desk().platformPlaylists(token)
                delay(100)
            }
        }
        if(track) {
            ui.trackContextMenu(rememberCursorPositionProvider(), {menu=false}, {position ->
                action {ui.desk().insertRow(token,position)}
            }, playlists, {playlist -> action {ui.desk().addToPlaylist(token,playlist)}},
                favorites,{playlist->action {ui.desk().favoriteRow(token,playlist)}}, currentComposer)
        } else {
            ui.onlinePlaylistContextMenu(rememberCursorPositionProvider(),{menu=false},
                {action {ui.desk().playPlaylist(token);memory.localSearch=false;memory.localText=""}},
                {action {ui.desk().subscribePlaylist(token)}},if(row["album"]==true) null else favorites,currentComposer)
        }
    }
}

@Composable
private fun OnlinePage(ui: SaltNativeUi, platform: AccountPlatform) {
    val memory=remember(ui,platform) { ui.pageMemory(platform) { PageMemory(platform,ui.desk().layout(platform),ui.desk().platformHome(platform)) } as PageMemory }
    var state by remember(ui, platform) { mutableStateOf<NativeDesk.State?>(if(ui.available()) ui.desk().snapshot(platform) else null) }
    var enabled by remember(ui) { mutableStateOf(ui.available()) }
    var coverMode by remember(ui) {mutableStateOf(ui.desk().coverMode())}
    val action: (() -> Unit) -> Unit = { block ->
        try { block() }
        catch (failure: Exception) { ui.desk().error("\u64cd\u4f5c\u672a\u5b8c\u6210\uff08${failure.javaClass.simpleName}\uff09\uff0c\u8bf7\u68c0\u67e5\u6388\u6743\u548c\u9002\u914d\u72b6\u6001\u3002") }
    }
    // Publish synchronous list changes in the event that produced them. Polling handles background work.
    val catalogAction: (() -> Unit) -> Unit = { block ->
        action {
            block()
            state = if (ui.available()) ui.desk().snapshot(platform) else null
        }
    }
    LaunchedEffect(ui, platform) {
        while (true) {
            enabled = ui.available()
            coverMode=ui.desk().coverMode()
            if (enabled) try {
                val home=ui.desk().platformHome(platform)
                if ((state?.login()?.phase()!=AccountLoginController.Phase.RESTORING || home==Catalog.View.DISCOVER) && ui.desk().enter(platform)) {
                    memory.view=home; memory.localSearch=false; memory.localText=""
                }
                state=ui.desk().snapshot(platform)
            } catch (_: Exception) { /* Retain the last rendered catalog on a transient poll failure. */ }
            else state=null
            delay(100)
        }
    }
    DisposableEffect(ui, platform) {
        val lease = ui.pageEntered(platform)
        onDispose { memory.cookieLogin=false;ui.pageLeft(lease); ui.desk().leave(); ui.releaseCovers() }
    }
    val palette = ui.palette(currentComposer)
    val styles = remember(palette) { CatalogStyles(palette) }
    val catalog = state?.catalog()?.takeIf { it["platform"] == platform.name }
    val login = state?.login()
    val rows = catalog?.get("items") as? List<*>
    val prefetchTokens=remember(rows,catalog?.get("infinite")) {
        val candidates=if(catalog?.get("infinite")==true) rows.orEmpty().takeLast(30) else rows.orEmpty()
        candidates.mapNotNull { (it as? Map<*,*>)?.get("token") as? String }
    }
    LaunchedEffect(ui,prefetchTokens) { ui.prefetchCovers(prefetchTokens) }
    val middleLabel=remember(rows,catalog?.get("view")) {
        when(catalog?.get("view")) {
            "FOLDER","COLLECTION" -> ""
            "AUTHOR_VIDEOS" -> "\u66f4\u65b0\u65f6\u95f4"
            "AUTHOR_AUDIO","AUDIO" -> "\u53d1\u5e03\u65e5\u671f"
            else -> if(rows?.any { ((it as? Map<*,*>)?.get("collection") as? String).orEmpty().isNotBlank() }==true) "\u5408\u96c6" else ""
        }
    }
    val audioRows=catalog?.get("view") in listOf("AUTHOR_AUDIO","AUDIO") || rows?.firstOrNull()?.let {(it as? Map<*,*>)?.get("audio")==true}==true
    val listState = memory.list
    val location=listOf(catalog?.get("view"),catalog?.get("page"),catalog?.get("title"),catalog?.get("filter"),catalog?.get("sort"),catalog?.get("pageLimit"))
    LaunchedEffect(location) {
        // Schedule the next layout rather than forcing remeasure while LazyColumn applies new items.
        if(memory.location!=location) { memory.location=location; listState.requestScrollToItem(0) }
    }
    var downScroll by remember(ui,platform) { mutableIntStateOf(0) }
    val infinite=catalog?.get("infinite")==true
    val loadToken=(catalog?.get("loadToken") as? String).orEmpty()
    LaunchedEffect(ui,platform,loadToken,infinite,catalog?.get("loadingMore"),catalog?.get("loadingAll")) {
        if(infinite && catalog?.get("more")==true && catalog["loadingMore"]!=true && catalog["loadingAll"]!=true && (catalog["error"] as? String).isNullOrEmpty()) {
            var previous=Triple(listState.firstVisibleItemIndex,listState.firstVisibleItemScrollOffset,downScroll)
            snapshotFlow {Triple(listState.firstVisibleItemIndex,listState.firstVisibleItemScrollOffset,downScroll)}.collect { position ->
                val forward=position.first>previous.first || position.first==previous.first && position.second>previous.second || position.third>previous.third
                previous=position
                val layout=listState.layoutInfo
                if(forward && (layout.visibleItemsInfo.lastOrNull()?.index ?: -1)>=layout.totalItemsCount-3) {
                    catalogAction {ui.desk().loadMore(platform,loadToken)}
                }
            }
        }
    }
    // Salt paints the window backdrop below navigation; an opaque page would hide its effects.
        BoxWithConstraints(Modifier.fillMaxSize()) {
        val narrow=maxWidth<600.dp
        val narrowHeader=maxWidth<640.dp
        val columns=when(memory.layout) {ListLayout.SINGLE -> 1; ListLayout.DOUBLE -> if(maxWidth>=600.dp) 2 else 1; ListLayout.CARDS -> (maxWidth.value/210f).toInt().coerceIn(1,6)}
        Column(Modifier.fillMaxSize()) {
        val secondary=enabled && catalog?.get("back")==true
        if(!secondary) AccountHeader(ui, platform, login, action, memory, narrowHeader, catalog, enabled)
        if(enabled) {
            val title=catalog?.get("title") as? String ?: ""
            val folder=catalog?.get("view") in listOf("FOLDER","COLLECTION")
            val author=catalog?.get("view") in listOf("AUTHOR_VIDEOS","AUTHOR_COLLECTIONS","AUTHOR_AUDIO")
            val sortAuthor=catalog?.get("view") in listOf("AUTHOR_VIDEOS","AUTHOR_AUDIO")
            Column(Modifier.fillMaxWidth().padding(horizontal=if(secondary && ui.nativeSecondaryHeaderAvailable()) 0.dp else 16.dp).padding(bottom=8.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                CatalogTitle(ui,platform,if(author) (catalog?.get("authorName") as? String).orEmpty() else title,
                    if(folder || author) (catalog?.get("totalCount") as? Number)?.toLong() ?: -1 else -1,
                    catalogAction,memory,(catalog?.get("sort") as? String) ?: "DEFAULT",catalog?.get("back")==true,folder,author,sortAuthor,catalog?.get("canPlayAll")==true)
                if(author) NativeButtons(ui,listOf(
                    NativeButton("\u89c6\u9891",catalog?.get("view")=="AUTHOR_VIDEOS") {action {ui.desk().authorTab(false)}},
                    NativeButton("\u5408\u96c6",catalog?.get("view")=="AUTHOR_COLLECTIONS") {action {ui.desk().authorTab(true)}},
                    NativeButton("\u97f3\u9891",catalog?.get("view")=="AUTHOR_AUDIO") {action {ui.desk().authorAudio()}}))
            }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp).onPointerEvent(PointerEventType.Scroll) {
            if(it.changes.any {change -> change.scrollDelta.y>0f}) downScroll++
        }, state = listState,
            contentPadding = PaddingValues(bottom = 140.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (!enabled) {
                item { NativeText(ui, "\u539f\u751f\u9875\u9762\u5df2\u505c\u7528\uff0c\u8bf7\u8fd4\u56de\u5e76\u68c0\u67e5\u6a21\u7ec4\u6388\u6743\u3002") }
            } else {
                if(memory.cookieLogin && (platform==AccountPlatform.NETEASE || platform==AccountPlatform.QQMUSIC)) item {
                    CookieLoginForm(ui,platform){memory.cookieLogin=false}
                }
                if (login?.phase() != AccountLoginController.Phase.LOGGED_IN) item {
                    Column(Modifier.padding(8.dp)) {
                        if (login?.phase()?.name in listOf("RESTORING", "CREATING", "WAITING_SCAN", "WAITING_CONFIRMATION", "VERIFICATION_REQUIRED", "WEB_LOGIN", "COOKIE_LOGIN", "EXPIRED", "ERROR")) {
                            NativeText(ui, login?.status() ?: "", modifier = Modifier.padding(8.dp))
                        }
                        if(loginNeedsRecovery(login)) NativeButtons(ui,listOf(
                            NativeButton("重新登录") {action {ui.desk().action(platform,NativeDesk.Action.LOGIN)}},
                            NativeButton("退出登录") {action {ui.desk().action(platform,NativeDesk.Action.LOGOUT)}}))
                        if (platform == AccountPlatform.APPLEMUSIC || platform == AccountPlatform.QQMUSIC || platform == AccountPlatform.NETEASE && login?.phase()?.name in listOf("VERIFICATION_REQUIRED", "ERROR", "EXPIRED")) {
                            NativeRow(ui, "\u5b98\u65b9\u7f51\u9875\u767b\u5f55", click = { action { ui.desk().action(platform, NativeDesk.Action.WEB_LOGIN) } })
                        }
                        if(!memory.cookieLogin && (platform==AccountPlatform.NETEASE || platform==AccountPlatform.QQMUSIC)) NativeRow(ui,"填写 Cookie 登录（临时方式）",click={
                            action {ui.desk().action(platform,NativeDesk.Action.CANCEL_LOGIN)}
                            memory.cookieLogin=true
                        })
                        if (login?.phase() in listOf(AccountLoginController.Phase.RESTORING, AccountLoginController.Phase.CREATING, AccountLoginController.Phase.WEB_LOGIN,AccountLoginController.Phase.COOKIE_LOGIN)) {
                            val cancelLabel = if (login?.phase() == AccountLoginController.Phase.WEB_LOGIN) "\u53d6\u6d88\u7f51\u9875\u767b\u5f55" else "\u53d6\u6d88\u767b\u5f55"
                            NativeRow(ui, cancelLabel, click = { action { ui.desk().action(platform, NativeDesk.Action.CANCEL_LOGIN) } })
                        }
                        login?.qrContent()?.takeIf { login.qrImage()==null }?.let { uri ->
                            Qr(ui, uri.toASCIIString())
                            NativeRow(ui, "\u53d6\u6d88\u5f85\u786e\u8ba4\u767b\u5f55", click = {
                                action { ui.desk().action(platform, NativeDesk.Action.CANCEL_LOGIN) }
                            })
                        }
                        login?.qrImage()?.let { bytes ->
                            val image = remember(bytes.contentHashCode()) { runCatching { ui.thumbnail(bytes) }.getOrNull() }
                            DisposableEffect(image) { onDispose { image?.close() } }
                            if(image != null) Image(image.bitmap(), platform.label()+" 登录二维码", Modifier.size(240.dp).background(Color.White), contentScale = ContentScale.Fit)
                            NativeRow(ui, "\u53d6\u6d88\u5f85\u786e\u8ba4\u767b\u5f55", click = {
                                action { ui.desk().action(platform, NativeDesk.Action.CANCEL_LOGIN) }
                            })
                        }
                    }
                }
                if(platform==AccountPlatform.APPLEMUSIC) item {NativeText(ui,NativeDesk.APPLE_PLAYBACK_INFO,modifier=Modifier.padding(8.dp))}
                if(platform==AccountPlatform.BILIBILI && catalog?.get("view") in listOf("DISCOVER","MUSIC_HOT","MUSIC_ORIGINAL")) item {
                    NativeButtons(ui, listOf(Catalog.View.DISCOVER to "\u70ed\u95e8\u89c6\u9891",Catalog.View.MUSIC_HOT to "\u97f3\u4e50\u70ed\u95e8\u699c",Catalog.View.MUSIC_ORIGINAL to "\u539f\u521b\u699c").map { (destination,label) ->
                        NativeButton(label, catalog?.get("view")==destination.name) {
                            action {ui.desk().browse(platform,destination);memory.view=Catalog.View.DISCOVER}
                        }
                    })
                }
                if(platform==AccountPlatform.QQMUSIC && catalog?.get("view") in listOf("DISCOVER","DAILY","PERSONAL_RADIO")) item {
                    NativeButtons(ui, listOf(Catalog.View.DISCOVER to "推荐歌单",Catalog.View.DAILY to "每日推荐",Catalog.View.PERSONAL_RADIO to "猜你喜欢").map { (destination,label) ->
                        NativeButton(label,catalog?.get("view")==destination.name) {
                            action {ui.desk().browse(platform,destination);memory.view=Catalog.View.DISCOVER}
                        }
                    })
                }
                if(platform==AccountPlatform.NETEASE && catalog?.get("view") in listOf("DISCOVER","DAILY","PERSONAL_RADIO","PERSONAL_PLAYLISTS","NEW_SONGS")) item {
                    val tabs = listOf(Catalog.View.DISCOVER to "推荐歌单",Catalog.View.DAILY to "每日推荐",
                        Catalog.View.PERSONAL_RADIO to "音乐漫游",Catalog.View.PERSONAL_PLAYLISTS to "私人歌单",Catalog.View.NEW_SONGS to "推荐新歌").map { (destination,label) ->
                        NativeButton(label,catalog?.get("view")==destination.name) {
                            action {ui.desk().browse(platform,destination);memory.view=Catalog.View.DISCOVER}
                        }
                    }
                    (if(narrow) tabs.chunked(3) else listOf(tabs)).forEach { NativeButtons(ui,it) }
                }
                if(!rows.isNullOrEmpty() && rows.first().let {(it as? Map<*,*>)?.get("kind")=="TRACK"} && columns==1 && memory.layout==ListLayout.SINGLE) item {
                    Row(Modifier.fillMaxWidth()) {
                        Spacer(Modifier.width(coverWidth(platform,coverMode,audioRows)))
                        NativeText(ui,if(platform==AccountPlatform.BILIBILI) if(audioRows) "\u97f3\u9891 / \u4f5c\u8005" else "\u89c6\u9891 / \u4f5c\u8005" else "\u6b4c\u66f2 / \u4f5c\u8005",true,primaryCell())
                        if(!narrow && middleLabel.isNotEmpty()) NativeText(ui,middleLabel,true,middleCell())
                        Column(Modifier.width(80.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                            NativeText(ui,"\u64ad\u653e\u91cf",true)
                            NativeText(ui,"\u65f6\u957f",true)
                        }
                    }
                }
                // One lazy interval; avoid allocating groups and item lambdas for the entire catalog.
                val rowCount=rows?.size ?: 0
                items(count=(rowCount+columns-1)/columns,key={ index -> (rows!![index*columns] as Map<*,*>)["token"] as String }) { index ->
                    val start=index*columns
                    val groupSize=minOf(columns,rowCount-start)
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(16.dp),verticalAlignment=Alignment.Top) {
                        repeat(groupSize) { column ->
                            val value=rows!![start+column]
                            Box(Modifier.weight(1f)) {CatalogRow(ui,styles,platform,value as Map<*,*>,memory,memory.layout==ListLayout.CARDS,columns>1 || narrow,coverMode,middleLabel,action)}
                        }
                        repeat(columns-groupSize) {Spacer(Modifier.weight(1f))}
                    }
                }
                if (catalog?.get("loaded") == true && rows.isNullOrEmpty()) item {
                    NativeText(ui, if(catalog["view"] == "SEARCH") "\u5f53\u9875\u6ca1\u6709\u53ef\u64ad\u653e\u7684\u641c\u7d22\u7ed3\u679c" else "\u5f53\u9875\u6682\u65e0\u53ef\u663e\u793a\u7684\u5185\u5bb9", true)
                }
                val page = (catalog?.get("page") as? Number)?.toInt() ?: 1
                val total = (catalog?.get("totalPages") as? Number)?.toInt() ?: 0
                val previous = page > 1
                val next = catalog?.get("more") == true
                if(infinite && next) item(key="load-more") {
                    PageButton(ui,if(catalog?.get("loadingMore")==true) "\u6b63\u5728\u52a0\u8f7d" else if((catalog?.get("error") as? String).isNullOrEmpty()) "\u52a0\u8f7d\u66f4\u591a" else "\u91cd\u8bd5\u52a0\u8f7d",
                        enabled=catalog?.get("loadingMore")!=true && catalog?.get("loadingAll")!=true,
                        click={catalogAction {ui.desk().loadMore(platform,loadToken)}})
                }
                if (!infinite && (previous || next)) item(key = "pagination") {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) { PageButton(ui, "\u4e0a\u4e00\u9875", enabled = previous && catalog?.get("loaded") == true && catalog["loadingAll"] != true,
                            click = { catalogAction { ui.desk().page(-1) } }) }
                        NativeText(ui, "$page/${if (total > 0) total.toString() else "?"}", modifier = Modifier.padding(horizontal = 16.dp))
                        Box(Modifier.weight(1f)) { PageButton(ui, "\u4e0b\u4e00\u9875", enabled = next && catalog?.get("loaded") == true && catalog["loadingAll"] != true,
                            click = { catalogAction { ui.desk().page(1) } }) }
                    }
                }
            }
        }
        }
        }
}

@Composable
private fun Qr(ui: SaltNativeUi, payload: String) {
    val qr = remember(payload) {
        require(payload.length <= 2048)
        QrCode.encodeText(payload, QrCode.Ecc.MEDIUM)
    }
    val draw: (DrawScope) -> Unit = { scope ->
        with(scope) {
            drawRect(Color.White)
            val cell = kotlin.math.floor(kotlin.math.min(size.width, size.height) / (qr.size + 8))
            val origin = Offset((size.width - cell * (qr.size + 8)) / 2, (size.height - cell * (qr.size + 8)) / 2)
            for (y in 0 until qr.size) for (x in 0 until qr.size) if (qr.getModule(x, y)) {
                drawRect(Color.Black, origin + Offset((x + 4) * cell, (y + 4) * cell), Size(cell, cell))
            }
        }
    }
    ui.canvas(Modifier.size(240.dp).semantics { contentDescription = "\u5b98\u65b9 App \u767b\u5f55\u4e8c\u7ef4\u7801" }, draw, currentComposer)
}
