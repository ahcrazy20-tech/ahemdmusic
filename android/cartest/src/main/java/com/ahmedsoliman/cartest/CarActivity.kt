package com.ahmedsoliman.cartest

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.drawable.Drawable
import android.media.MediaMetadata
import android.media.browse.MediaBrowser
import android.media.browse.MediaBrowser.MediaItem
import android.media.session.MediaController
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.View
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.concurrent.thread

/**
 * A pretend car screen. Android Auto itself doesn't run on a virtual phone, so this small
 * app does what it does: connects to Tarab from outside as a media browser, draws tabs,
 * groups, grids and lists by the same hints, paints tab icons in one colour, and loads
 * pictures by their addresses without any special permission.
 *
 *   am start -n com.ahmedsoliman.cartest/.CarActivity --es page as_home [--ei down 600]
 *   … --es tap <media id>      plays a row
 *   … --es say "عمرو دياب"      plays by voice
 *   … --es page now            the player
 *
 * Everything it sees goes to the log under CARTEST.
 */
class CarActivity : Activity() {

    private lateinit var browser: MediaBrowser
    private var tabs: List<MediaItem> = emptyList()
    private var asked: Intent? = null
    /** How each folder seen so far wants its inside drawn. */
    private val styles = HashMap<String, Bundle>()

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        if (android.os.Build.VERSION.SDK_INT >= 28)
            window.attributes = window.attributes.apply { layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES }
        asked = intent
        browser = MediaBrowser(this, ComponentName(TARAB, "com.ahmedsoliman.asmusic.core.PlaybackService"), object : MediaBrowser.ConnectionCallback() {
            override fun onConnected() {
                log("connected root=${browser.root} hints=${browser.extras?.keySet()?.joinToString()}")
                load(browser.root) { tabs = it; asked?.let(::act) }
            }
            override fun onConnectionFailed() = log("refused")
        }, null)
        browser.connect()
    }

    override fun onNewIntent(i: Intent) { super.onNewIntent(i); if (tabs.isEmpty()) asked = i else act(i) }
    override fun onDestroy() { browser.disconnect(); super.onDestroy() }

    private fun log(s: String) { Log.i("CARTEST", s) }

    private fun load(id: String, then: (List<MediaItem>) -> Unit) {
        val at = System.currentTimeMillis()
        browser.unsubscribe(id)
        var first = true
        browser.subscribe(id, object : MediaBrowser.SubscriptionCallback() {
            override fun onChildrenLoaded(parent: String, items: MutableList<MediaItem>) {
                if (!first) return
                first = false
                log("page $parent rows=${items.size} ms=${System.currentTimeMillis() - at}")
                items.forEach { i ->
                    val d = i.description
                    d.extras?.let { styles[i.mediaId.orEmpty()] = it }
                    log("row ${if (i.isPlayable) "play" else "open"} [${d.extras?.getString(GROUP).orEmpty()}] ${d.title} / ${d.subtitle ?: ""} <${i.mediaId}> ${d.iconUri}")
                }
                log("end $parent")
                then(items)
            }
            override fun onError(parent: String) = log("page $parent error")
        })
    }

    private fun act(i: Intent) {
        val c = MediaController(this, browser.sessionToken)
        i.getStringExtra("tap")?.let { log("tap $it"); c.transportControls.playFromMediaId(it, null); return }
        i.getStringExtra("say")?.let { log("say $it"); c.transportControls.playFromSearch(it, null); return }
        i.getStringExtra("press")?.let { p ->
            c.playbackState?.customActions?.firstOrNull { it.action.endsWith(p) }?.let { log("press ${it.name}"); c.transportControls.sendCustomAction(it, null) }
            return
        }
        val page = i.getStringExtra("page") ?: return
        if (page == "now") return now(c)
        val down = i.getIntExtra("down", 0)
        load(page) { draw(page, it, down) }
    }

    // ------------------------------------------------------------------- drawing

    private fun px(dp: Int) = (dp * resources.displayMetrics.density).toInt()

    private fun picture(uri: Uri?, into: ImageView, onlyShape: Boolean = false) {
        if (uri == null) return
        thread {
            val at = System.currentTimeMillis()
            runCatching {
                val d: Drawable? = if (uri.scheme == "android.resource") {
                    val r = packageManager.getResourcesForApplication(uri.authority!!)
                    r.getDrawable(r.getIdentifier(uri.lastPathSegment, uri.pathSegments[0], uri.authority), null)
                } else contentResolver.openInputStream(uri)!!.use { android.graphics.drawable.BitmapDrawable(resources, BitmapFactory.decodeStream(it)!!) }
                log("picture ok ${System.currentTimeMillis() - at} ms ${d?.intrinsicWidth}x${d?.intrinsicHeight} $uri")
                runOnUiThread { into.setImageDrawable(d); if (onlyShape) into.setColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN) }
            }.onFailure { log("picture FAILED $uri $it") }
        }
    }

    private fun text(s: CharSequence?, sp: Float, color: Int = Color.WHITE, lines: Int = 1) = TextView(this).apply {
        text = s; textSize = sp; setTextColor(color); maxLines = lines; ellipsize = android.text.TextUtils.TruncateAt.END
    }

    private fun draw(page: String, items: List<MediaItem>, down: Int) {
        val hints = styles[page] ?: browser.extras
        val folders = hints?.getInt(FOLDERS_AS, 2) ?: 2
        val songs = hints?.getInt(SONGS_AS, 1) ?: 1
        val all = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.rgb(18, 18, 20)) }
        val bar = LinearLayout(this).apply { gravity = Gravity.CENTER; setPadding(0, px(6), 0, px(4)) }
        for (t in tabs) bar.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            alpha = if (t.mediaId == page) 1f else 0.6f
            addView(ImageView(context).also { picture(t.description.iconUri, it, onlyShape = true) }, LinearLayout.LayoutParams(px(26), px(26)))
            addView(text(t.description.title, 13f).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(-1, -2))
        }, LinearLayout.LayoutParams(0, -2, 1f))
        all.addView(bar)
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(px(20), 0, px(20), px(20)) }
        var group: String? = null
        var grid: GridLayout? = null
        for (i in items.take(60)) {
            val d = i.description
            val g = d.extras?.getString(GROUP)
            if (g != group) { group = g; grid = null; body.addView(text(g, 15f, Color.LTGRAY).apply { setPadding(0, px(12), 0, px(6)) }) }
            val inGrid = (if (i.isPlayable) songs else folders) == 2
            val pic = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP; clipToOutline = true; setBackgroundColor(Color.DKGRAY)
                outlineProvider = object : android.view.ViewOutlineProvider() {
                    override fun getOutline(v: View, o: android.graphics.Outline) = o.setRoundRect(0, 0, v.width, v.height, px(8).toFloat())
                }
            }
            picture(d.iconUri, pic)
            if (inGrid) {
                val into = grid ?: GridLayout(this).apply { columnCount = 5 }.also { grid = it; body.addView(it) }
                val w = (resources.displayMetrics.widthPixels - px(40)) / 5
                into.addView(LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL; setPadding(px(6), px(4), px(6), px(8))
                    addView(pic, LinearLayout.LayoutParams(w - px(12), w - px(12)))
                    addView(text(d.title, 14f).apply { setPadding(0, px(4), 0, 0) })
                    addView(text(d.subtitle, 12f, Color.GRAY))
                }, ViewSize(w))
            } else {
                grid = null
                body.addView(LinearLayout(this).apply {
                    gravity = Gravity.CENTER_VERTICAL; setPadding(0, px(5), 0, px(5))
                    addView(pic, LinearLayout.LayoutParams(px(52), px(52)))
                    addView(LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL; setPadding(px(14), 0, px(14), 0)
                        addView(text(d.title, 17f, lines = 2)); addView(text(d.subtitle, 13f, Color.GRAY))
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                })
            }
        }
        val scroll = ScrollView(this).apply { addView(body) }
        all.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(all)
        scroll.post { scroll.scrollTo(0, px(down)) }
    }

    @Suppress("FunctionName")
    private fun ViewSize(w: Int) = GridLayout.LayoutParams().apply { width = w }

    private fun now(c: MediaController) {
        val m = c.metadata
        val title = m?.getString(MediaMetadata.METADATA_KEY_TITLE)
        val artist = m?.getString(MediaMetadata.METADATA_KEY_ARTIST)
        val art = m?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: m?.getBitmap(MediaMetadata.METADATA_KEY_ART)
        log("now state=${c.playbackState?.state} title=$title artist=$artist art=${art?.width}x${art?.height} queue=${c.queue?.size} buttons=${c.playbackState?.customActions?.joinToString { it.name.toString() }}")
        val all = LinearLayout(this).apply { gravity = Gravity.CENTER; setBackgroundColor(Color.rgb(18, 18, 20)); setPadding(px(30), 0, px(30), 0) }
        all.addView(ImageView(this).apply { setImageBitmap(art); setBackgroundColor(Color.DKGRAY) }, LinearLayout.LayoutParams(px(220), px(220)))
        all.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(px(30), 0, 0, 0)
            addView(text(title, 26f, lines = 2)); addView(text(artist, 18f, Color.LTGRAY))
            val r = packageManager.getResourcesForApplication(TARAB)
            addView(LinearLayout(context).apply {
                setPadding(0, px(24), 0, 0)
                c.playbackState?.customActions?.forEach { a ->
                    addView(ImageView(context).apply { setImageDrawable(r.getDrawable(a.icon, null)); setColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN) },
                        LinearLayout.LayoutParams(px(34), px(34)).apply { marginEnd = px(26) })
                }
            })
        }, LinearLayout.LayoutParams(0, -2, 1f))
        setContentView(all)
    }

    private companion object {
        const val TARAB = "com.ahmedsoliman.asmusic4"
        const val GROUP = "android.media.browse.CONTENT_STYLE_GROUP_TITLE_HINT"
        const val FOLDERS_AS = "android.media.browse.CONTENT_STYLE_BROWSABLE_HINT"
        const val SONGS_AS = "android.media.browse.CONTENT_STYLE_PLAYABLE_HINT"
    }
}
