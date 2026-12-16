package io.github.excusemi.pulsesquared.remotehelp

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.view.PixelCopy
import android.view.View
import android.view.ViewGroup
import androidx.activity.OnBackPressedDispatcherOwner
import androidx.activity.findViewTreeOnBackPressedDispatcherOwner
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import io.github.excusemi.pulsesquared.MainRoutes
import io.github.excusemi.pulsesquared.TabNav
import java.io.ByteArrayOutputStream
import java.lang.ref.WeakReference
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/**
 * The testing session's hands on the app's own screens: reads the resumed activity's Compose semantics (merged, the
 * way a screen reader sees it) and acts on a node through its semantics actions (click, long click, scroll, set
 * text), Back through the app's own back dispatcher, a page through the main screens' navigation, a screenshot of
 * the app's window. Only this app's resumed activity and its own dialogs: when another app or a system screen (a
 * permission dialog) is in front, nothing runs. Everything that touches a view runs on the main thread.
 */
object RemoteUi {
    @Volatile private var resumed: WeakReference<Activity>? = null
    private val created = mutableListOf<WeakReference<View>>()
    @Volatile private var tracking = false

    /** The main screens' navigation while they show (set by [io.github.excusemi.pulsesquared.MainTabsHost]). */
    @Volatile var tabNav: WeakReference<TabNav>? = null

    private const val NOT_OPEN = "the app is not on screen on the phone; open it on the phone first"
    private const val SHOT_MAX = 400 * 1024

    @Volatile private var app: Application? = null

    fun install(app: Application) {
        this.app = app
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity: Activity) { resumed = WeakReference(activity) }
            override fun onActivityPaused(activity: Activity) { if (resumed?.get() === activity) resumed = null }
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }

    /** From the first session on: each new Compose window (a dialog, a menu) is known, next to the activity's own. */
    fun track() {
        if (tracking) return
        tracking = true
        val before = ViewRootForTest.onViewCreatedCallback
        ViewRootForTest.onViewCreatedCallback = { root ->
            before?.invoke(root)
            synchronized(created) {
                created.removeAll { it.get() == null }
                created += WeakReference(root.view)
            }
        }
    }

    /** For tests: the activity to use, as if it were resumed. */
    internal fun resumedForTest(activity: Activity?) { resumed = activity?.let { WeakReference(it) } }

    internal suspend fun run(c: RemoteCommand): RemoteRun.Done = when (c.kind) {
        "screen" -> guarded { onMain { a -> read(a).first.let { s -> RemoteRun.Done(true, s.json(), "screen of " + where(s)) } } }
        "tap", "long_tap", "type" -> action(c)
        "scroll" -> scroll(c)
        "back" -> after("back") { act -> back(act); null }
        "open" -> open(c)
        "screenshot" -> screenshot()
        else -> failed("unknown kind")
    }

    private fun failed(why: String) = RemoteRun.Done(false, JsonPrimitive(why), why)

    private fun where(s: UiScreen) = s.route ?: s.activity

    private class NotOpen : Exception(NOT_OPEN)

    /** [block] on the main thread with the resumed activity; [NotOpen] when there is none. */
    private suspend fun <T> onMain(block: (Activity) -> T): T = withContext(Dispatchers.Main) {
        val act = resumed?.get()?.takeIf { !it.isFinishing && !it.isDestroyed } ?: throw NotOpen()
        block(act)
    }

    private suspend fun guarded(block: suspend () -> RemoteRun.Done): RemoteRun.Done =
        try { block() } catch (e: NotOpen) { failed(NOT_OPEN) }

    /** Tap, long tap or type: acts on the main thread, then answers with the screen once it settled. */
    private suspend fun action(c: RemoteCommand): RemoteRun.Done = guarded {
        val target = c.args.str("target") ?: return@guarded failed("needs target (an id, a test tag or a text)")
        val text = c.args.str("text")
        if (c.kind == "type" && text == null) return@guarded failed("needs text")
        val (what, ok, logged) = onMain { a -> act(a, c.kind, target, text) }
        if (!ok) failed(what) else answer(what, logged)
    }

    /**
     * Finds [target] among the nodes that can take [kind] and acts on it (main thread): what was done, or why not, and
     * the App log's words for it ([UiNode.logShort]).
     */
    internal fun act(a: Activity, kind: String, target: String, text: String? = null): Triple<String, Boolean, String> {
        val (what, can) = when (kind) {
            "tap" -> "tap" to { n: UiNode -> n.clickable && !n.disabled }
            "long_tap" -> "long tap" to { n: UiNode -> n.longClickable && !n.disabled }
            "type" -> "type into" to { n: UiNode -> n.editable && !n.disabled }
            else -> return Triple("unknown kind", false, "unknown kind")
        }
        val (screen, handles) = read(a)
        val m = UiTarget.find(screen.nodes, target, what, can)
        if (m !is UiMatch.Found) return (m.failure(target) ?: "").let { Triple(it, false, it) }
        val c = handles.getValue(m.node.id).config
        val done = when (kind) {
            "tap" -> c.getOrNull(SemanticsActions.OnClick)?.action?.invoke()
            "long_tap" -> c.getOrNull(SemanticsActions.OnLongClick)?.action?.invoke()
            else -> {
                c.getOrNull(SemanticsActions.RequestFocus)?.action?.invoke()
                c.getOrNull(SemanticsActions.SetText)?.action?.invoke(AnnotatedString(text.orEmpty()))
            }
        }
        val line = what + " " + m.node.short()
        val logged = what + " " + m.node.logShort()
        return if (done == false) Triple("$line: the app did not take it", false, "$logged: the app did not take it") else Triple(line, true, logged)
    }

    /** Runs [block] (an answer of its own, or null) and answers with the screen once it settled. */
    private suspend fun after(what: String, block: (Activity) -> String?): RemoteRun.Done = guarded {
        val why = onMain(block)
        if (why != null) failed(why) else answer(what)
    }

    /**
     * The screen after an action: once two reads 150 ms apart are equal (after at least 300 ms, at most about 3 s).
     * [logged]: the App log's words for [done].
     */
    private suspend fun answer(done: String, logged: String = done): RemoteRun.Done {
        val screen = settled() ?: return RemoteRun.Done(true, JsonObject().apply { addProperty("done", done); addProperty("screen", "the app is not on screen on the phone now") }, logged)
        val out = JsonObject().apply { addProperty("done", done); add("screen", screen.json()) }
        return RemoteRun.Done(true, out, logged + ", now " + where(screen))
    }

    private suspend fun settled(): UiScreen? {
        delay(300)
        var last = runCatching { onMain { read(it).first } }.getOrNull() ?: return null
        repeat(18) {
            delay(150)
            val now = runCatching { onMain { read(it).first } }.getOrNull() ?: return null
            if (now.signature() == last.signature()) return now
            last = now
        }
        return last
    }

    // --- Reading the screen ---

    /** The activity's Compose roots, then its dialogs' and menus' (the newest last). */
    private fun roots(activity: Activity): List<ViewRootForTest> {
        val out = LinkedHashSet<ViewRootForTest>()
        fun walk(v: View) {
            if (v is ViewRootForTest) out += v
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(activity.window.decorView)
        synchronized(created) {
            created.mapNotNull { it.get() }
                .filter { it is ViewRootForTest && it.isAttachedToWindow && it.isShown && activityOf(it.context) === activity && it.rootView !== activity.window.decorView }
                .forEach { out += it as ViewRootForTest }
        }
        return out.toList()
    }

    private fun activityOf(c: Context?): Activity? {
        var x = c
        while (x != null) {
            if (x is Activity) return x
            x = (x as? ContextWrapper)?.baseContext
        }
        return null
    }

    /** One snapshot: the screen and each listed node's semantics node, by id. Main thread. */
    internal fun read(activity: Activity): Pair<UiScreen, Map<String, SemanticsNode>> {
        val nodes = mutableListOf<UiNode>()
        val handles = HashMap<String, SemanticsNode>()
        val roots = roots(activity)
        roots.forEachIndexed { i, root ->
            val v = root.view
            val at = IntArray(2).also { v.getLocationOnScreen(it) }
            val visible = intArrayOf(at[0], at[1], at[0] + v.width, at[1] + v.height)
            fun walk(n: SemanticsNode, path: String) {
                node(n, path, visible)?.let { nodes += it; handles[path] = n }
                n.children.forEachIndexed { j, child -> walk(child, "$path.$j") }
            }
            walk(root.semanticsOwner.rootSemanticsNode, "$i")
        }
        val route = runCatching { tabNav?.get()?.route }.getOrNull()
        return UiScreen(activity.javaClass.simpleName, route, nodes, roots.size) to handles
    }

    private fun node(n: SemanticsNode, id: String, visible: IntArray): UiNode? {
        val c = n.config
        if (c.contains(SemanticsProperties.InvisibleToUser) || c.contains(SemanticsProperties.HideFromAccessibility)) return null
        val p = n.positionOnScreen
        val w = n.size.width
        val h = n.size.height
        if (w <= 0 || h <= 0) return null
        val b = intArrayOf(p.x.toInt(), p.y.toInt(), p.x.toInt() + w, p.y.toInt() + h)
        val off = b[2] <= visible[0] || b[0] >= visible[2] || b[3] <= visible[1] || b[1] >= visible[3]
        val u = UiNode(
            id = id,
            text = c.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text }?.takeIf { it.isNotBlank() },
            desc = c.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ")?.takeIf { it.isNotBlank() },
            value = c.getOrNull(SemanticsProperties.EditableText)?.text,
            tag = c.getOrNull(SemanticsProperties.TestTag),
            role = c.getOrNull(SemanticsProperties.Role)?.toString(),
            toggle = c.getOrNull(SemanticsProperties.ToggleableState)?.name,
            selected = c.getOrNull(SemanticsProperties.Selected)?.takeIf { it },
            stateText = c.getOrNull(SemanticsProperties.StateDescription),
            editable = SemanticsActions.SetText in c,
            clickable = SemanticsActions.OnClick in c,
            longClickable = SemanticsActions.OnLongClick in c,
            scrollable = SemanticsActions.ScrollBy in c,
            disabled = SemanticsProperties.Disabled in c,
            offscreen = off,
            bounds = b,
        )
        val worth = u.text != null || u.desc != null || u.value != null || u.tag != null || u.role != null || u.toggle != null ||
            u.selected != null || u.clickable || u.longClickable || u.scrollable || u.editable
        return u.takeIf { worth }
    }

    // --- Scroll, Back, open ---

    /**
     * "direction" (up, down, left, right) scrolls the "target" (a scrollable node) or the largest one on screen by
     * most of its size; "target" alone scrolls until that node shows: into view when it is listed but out of sight,
     * else page by page down, then up, until it is listed.
     */
    private suspend fun scroll(c: RemoteCommand): RemoteRun.Done = guarded {
        val dir = c.args.str("direction")?.lowercase()
        val target = c.args.str("target")
        if (dir != null) {
            if (dir !in listOf("up", "down", "left", "right")) return@guarded failed("direction is up, down, left or right")
            val why = onMain { a -> page(a, target, dir) }
            return@guarded if (why != null) failed(why) else answer("scrolled $dir")
        }
        if (target == null) return@guarded failed("needs target or direction")
        var down = true
        var turned = false
        repeat(40) {
            val step = onMain { a ->
                val (screen, handles) = read(a)
                when (val m = UiTarget.find(screen.nodes, target, "scroll to")) {
                    is UiMatch.Ambiguous -> Step.Fail(m.failure(target)!!)
                    is UiMatch.Found -> {
                        val n = m.node
                        val sc = screen.scrollerOf(n)
                        val inside = !n.offscreen && (sc == null || (n.bounds[1] >= sc.bounds[1] && n.bounds[3] <= sc.bounds[3] && n.bounds[0] >= sc.bounds[0] && n.bounds[2] <= sc.bounds[2]))
                        if (inside || sc == null) Step.Done(n)
                        else {
                            val dy = if (n.bounds[1] < sc.bounds[1] || n.bounds[3] > sc.bounds[3]) (n.bounds[1] - (sc.bounds[1] + sc.height / 4)).toFloat() else 0f
                            val dx = if (n.bounds[0] < sc.bounds[0] || n.bounds[2] > sc.bounds[2]) (n.bounds[0] - sc.bounds[0]).toFloat() else 0f
                            handles.getValue(sc.id).config.getOrNull(SemanticsActions.ScrollBy)?.action?.invoke(dx, dy)
                            Step.Moved(screen.signature())
                        }
                    }
                    is UiMatch.None -> {
                        val main = screen.mainScrollable() ?: return@onMain Step.Fail("\"$target\" is not on the screen and nothing scrolls")
                        val dy = (if (down) 1 else -1) * main.height * 0.8f
                        handles.getValue(main.id).config.getOrNull(SemanticsActions.ScrollBy)?.action?.invoke(0f, dy)
                        Step.Moved(screen.signature())
                    }
                }
            }
            when (step) {
                is Step.Fail -> return@guarded failed(step.why)
                is Step.Done -> return@guarded answer("scrolled to ${step.node.short()}", "scrolled to ${step.node.logShort()}")
                is Step.Moved -> {
                    delay(350)
                    val moved = onMain { read(it).first.signature() } != step.before
                    if (!moved) {
                        if (turned) return@guarded failed("\"$target\" is not on the screen, scrolled through it all")
                        down = !down
                        turned = true
                    }
                }
            }
        }
        failed("\"$target\" did not show after scrolling")
    }

    private sealed class Step {
        class Fail(val why: String) : Step()
        class Done(val node: UiNode) : Step()
        class Moved(val before: Int) : Step()
    }

    private fun page(a: Activity, target: String?, dir: String): String? {
        val (screen, handles) = read(a)
        val sc = if (target != null) {
            when (val m = UiTarget.find(screen.nodes, target, "scroll", { it.scrollable })) {
                is UiMatch.Found -> m.node
                else -> return m.failure(target)
            }
        } else screen.mainScrollable() ?: return "nothing on the screen scrolls"
        val dx = when (dir) { "right" -> sc.width * 0.8f; "left" -> -sc.width * 0.8f; else -> 0f }
        val dy = when (dir) { "down" -> sc.height * 0.8f; "up" -> -sc.height * 0.8f; else -> 0f }
        handles.getValue(sc.id).config.getOrNull(SemanticsActions.ScrollBy)?.action?.invoke(dx, dy)
        return null
    }

    /** Back on the newest dialog of the app when one shows, else on the activity. */
    private fun back(a: Activity) {
        val top = roots(a).map { it.view }.lastOrNull { it.rootView !== a.window.decorView }?.findViewTreeOnBackPressedDispatcherOwner()
        (top ?: a as? OnBackPressedDispatcherOwner)?.onBackPressedDispatcher?.onBackPressed()
    }

    /** The routes "open" knows: every page of the main screens, arguments as {name}. */
    fun knownRoutes(): List<String> = (MainRoutes.tabRoots + MainRoutes.appPages + MainRoutes.subPages).map { it.route }

    /** The known route [route] stands for ("Category/{id}" for "Category/x"), or null. */
    internal fun routeOf(route: String): String? {
        if ('{' in route || route.isBlank()) return null
        fun parts(r: String) = r.substringBefore('?').split('/')
        val asked = parts(route)
        return knownRoutes().firstOrNull { k ->
            val p = parts(k)
            p.size == asked.size && p.indices.all { i -> p[i] == asked[i] || (p[i].startsWith("{") && asked[i].isNotEmpty()) }
        }
    }

    /**
     * The app on screen for "open": when it is not, its launcher activity is started (the task comes to the front) and
     * [waitMs] waited for it. Android lets a background app start an activity only under its exemptions (the app has a
     * companion watch associated); when it is still not on screen, why. Null: on screen.
     */
    internal suspend fun front(start: () -> Boolean, shown: () -> Boolean, waitMs: Long = 3_000): String? {
        if (shown()) return null
        if (!start()) return "the app is not on screen and could not be started; open it on the phone first"
        var waited = 0L
        while (waited < waitMs) {
            if (shown()) return null
            delay(100)
            waited += 100
        }
        return if (shown()) null else "the app is not on screen and Android kept it in the background; open it on the phone first"
    }

    /** Starts the app's launcher activity: its task comes to the front. False when it could not be asked. */
    private fun bringToFront(app: Application): Boolean {
        val i = app.packageManager.getLaunchIntentForPackage(app.packageName)
            ?.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT) ?: return false
        return runCatching { app.startActivity(i) }.isSuccess
    }

    private fun onScreen(): Boolean = resumed?.get()?.let { !it.isFinishing && !it.isDestroyed } == true

    private suspend fun open(c: RemoteCommand): RemoteRun.Done {
        val route = c.args.str("route")?.trim() ?: return failed("needs route; known: " + knownRoutes().joinToString(", "))
        val known = routeOf(route) ?: return failed("unknown route \"$route\"; known: " + knownRoutes().joinToString(", "))
        val a = app ?: return failed(NOT_OPEN)
        front(start = { bringToFront(a) }, shown = ::onScreen)?.let { return failed(it) }
        // A main screen that just came up names its navigation a moment after it resumed.
        repeat(20) { if (tabNav?.get() == null) delay(100) }
        return after("opened $route") { _ ->
            val nav = tabNav?.get() ?: return@after "the main screens are not open, so no page can be opened"
            if (MainRoutes.tabRoots.any { it.route == known }) nav.select(route) else nav.open(route)
            null
        }
    }

    // --- Screenshot ---

    private suspend fun screenshot(): RemoteRun.Done = guarded {
        val (activity, decor) = onMain { it to it.window.decorView }
        if (decor.width <= 0 || decor.height <= 0) return@guarded failed("the window has no size yet")
        val bmp = Bitmap.createBitmap(decor.width, decor.height, Bitmap.Config.ARGB_8888)
        val copied = suspendCancellableCoroutine { cont ->
            runCatching {
                PixelCopy.request(activity.window, bmp, { r -> if (cont.isActive) cont.resume(r == PixelCopy.SUCCESS) }, Handler(Looper.getMainLooper()))
            }.onFailure { if (cont.isActive) cont.resume(false) }
        }
        onMain { a ->
            val canvas = Canvas(bmp)
            if (!copied) decor.draw(canvas)
            // The app's dialogs and menus are windows of their own: drawn over it, the dialog's dim too.
            val base = IntArray(2).also { decor.getLocationOnScreen(it) }
            roots(a).map { it.view.rootView }.distinct().filter { it !== decor }.forEach { v ->
                val at = IntArray(2).also { v.getLocationOnScreen(it) }
                canvas.drawColor(Color.argb(82, 0, 0, 0))
                canvas.save()
                canvas.translate((at[0] - base[0]).toFloat(), (at[1] - base[1]).toFloat())
                runCatching { v.draw(canvas) }
                canvas.restore()
            }
        }
        val (format, bytes) = withContext(Dispatchers.Default) { encode(bmp) }
        bmp.recycle()
        val out = JsonObject().apply {
            addProperty("format", format)
            addProperty("width", decor.width)
            addProperty("height", decor.height)
            addProperty("size", bytes.size)
            addProperty("base64", Base64.encodeToString(bytes, Base64.NO_WRAP))
        }
        RemoteRun.Done(true, out, "screenshot ($format, ${bytes.size / 1024} kB)")
    }

    /** PNG when it fits in [SHOT_MAX], else JPEG, smaller until it fits. */
    private fun encode(b: Bitmap): Pair<String, ByteArray> {
        fun bytes(bm: Bitmap, f: Bitmap.CompressFormat, q: Int) = ByteArrayOutputStream().also { bm.compress(f, q, it) }.toByteArray()
        bytes(b, Bitmap.CompressFormat.PNG, 100).let { if (it.size <= SHOT_MAX) return "png" to it }
        for (q in listOf(85, 70)) bytes(b, Bitmap.CompressFormat.JPEG, q).let { if (it.size <= SHOT_MAX) return "jpg" to it }
        var scale = 0.75f
        while (true) {
            val s = Bitmap.createScaledBitmap(b, (b.width * scale).toInt().coerceAtLeast(1), (b.height * scale).toInt().coerceAtLeast(1), true)
            val j = bytes(s, Bitmap.CompressFormat.JPEG, 70)
            if (s !== b) s.recycle()
            if (j.size <= SHOT_MAX || scale < 0.3f) return "jpg" to j
            scale *= 0.75f
        }
    }
}
