package com.itsluminous.hikviewer.ui.grid

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Rect
import android.graphics.Region
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.graphics.createBitmap
import androidx.core.view.isVisible
import com.itsluminous.hikviewer.R
import com.itsluminous.hikviewer.data.NamePosition
import com.itsluminous.hikviewer.databinding.ViewCameraTileBinding
import com.itsluminous.hikviewer.player.StillSink
import com.itsluminous.hikviewer.player.TileLiveness
import com.itsluminous.hikviewer.player.TilePlayer
import com.itsluminous.hikviewer.player.TileState
import com.itsluminous.hikviewer.ui.common.BurnInShift
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.ceil
import kotlin.math.floor

/**
 * One camera in the grid: a `SurfaceView` for the decoder, the camera name (shown per
 * [showName], and always while the spinner or the Retry overlay is up, so the user knows which
 * camera is loading or failed), a small spinner while nothing has been drawn yet, a dim scrim
 * with a centred retry icon while the stream is down (a long press on the icon opens the
 * decoder's own error text, [showDecoderDetail]), and a dot in the top-right corner that is
 * green while pictures reach the screen and red otherwise ([framesFlowing]; the player samples
 * it twice a second, so the dot never redraws per frame).
 *
 * Focus is a 4 dp accent border drawn by [TileFocusOverlay], the tile's last child, entirely
 * inside the tile; a tile picked up for a move ([lifted]) gets a thicker border and an accent
 * wash. The border hides after 5 s without input ([focusVisualShown], driven by the grid) and the
 * tile keeps focus meanwhile. Nothing in a grid tile is scaled or elevated, and the `SurfaceView`
 * is never animated: animating the tile re-positioned the surface on every frame, which on Android 10
 * races the surface's own creation/destruction (`SurfaceView.positionChanged →
 * applySurfaceTransforms`, a use-after-free in `libgui`) and crashed the MiTV at launch while 16
 * surfaces were being created. The burn-in shift moves the whole window's content a few pixels
 * once every few minutes, and only after the surfaces have been quiet for a while ([BurnInShift]).
 * The phone camera screen zooms its one picture ([setPictureTransform]): a scale and shift of the
 * `SurfaceView` and the still. The screen sets a restored zoom before the surface's first frame,
 * as the burn-in shift sets its offset, and moves the picture under the fingers only while
 * [surfaceSettled]. The grid never zooms. The overlays stay as they are.
 *
 * The tile clips its children, and that is load-bearing. A `SurfaceView` below the window punches
 * its hole in `draw()`; up to Android 11 that is `canvas.drawColor(0, CLEAR)` over the *current
 * clip*, and a child of a `clipChildren = false` parent is not clipped to its own bounds, so the
 * clear reaches the nearest clipping ancestor: the whole grid. Twelve surfaces then each wipe
 * every dot, label and border drawn before them, and only the last-drawn tile keeps its overlays
 * (the round-4 symptom: one dot, a focus border only when the focused tile happened to be drawn
 * last). Android 12+ punches exactly the view's bounds, which is why the API 34 emulator never
 * showed it. The surfaces are media overlays so they stack above any other surface (a decoder's
 * sideband layer, say) but still below the window that carries the overlays.
 *
 * A mouse pointer entering the tile requests focus so hover behaves like D-pad navigation;
 * click/OK/tap are the normal click and a long press (held OK, long click or long touch) is the
 * long click, which the grid turns into a menu. The surface is handed to the owner through
 * [onSurface] whenever it is created or destroyed.
 */
class CameraTileView
    @JvmOverloads
    constructor(
        context: Context,
        attrs: AttributeSet? = null,
    ) : FrameLayout(context, attrs),
        StillSink {
        private val binding = ViewCameraTileBinding.inflate(LayoutInflater.from(context), this)

        private val mainThread = Handler(Looper.getMainLooper())

        /** Two thumbnail bitmaps: the pool writes the back one while the front one is on screen. */
        private var frontStill: Bitmap? = null
        private var backStill: Bitmap? = null

        /** Receives the live surface, or null when it is gone. */
        var onSurface: ((android.view.Surface?) -> Unit)? = null

        /** The video surface. */
        val surfaceView: View get() = binding.surface

        /** The retry icon in the middle of the Retry overlay; shown only while [showsRetry]. */
        val retryButton: View get() = binding.retry

        /**
         * True from the surface's creation callback until its destruction begins. A `SurfaceView`
         * moved while its surface is created or destroyed is the Android 10 crash described above.
         */
        var surfaceAlive: Boolean = false
            private set

        /**
         * True while [surfaceAlive] and the surfaces of the whole app have been quiet as long as
         * the burn-in shift waits before it moves anything ([BurnInShift.surfacesQuiet]). The
         * phone camera screen lets a pinch or a pan move the picture only then: right after the
         * screen opens or turns, or while the grid behind it lets its surfaces go, a pinch waits.
         */
        val surfaceSettled: Boolean
            get() = surfaceAlive && BurnInShift.surfacesQuiet()

        /** True while [setPictureTransform] has the picture away from the plain 1x fit. */
        private var pictureTransformed = false

        private val windowLocation = IntArray(2)

        /** Reused for the picture's clip bounds; the views copy it. */
        private val pictureClip = Rect()

        /** Reused to read a picture view's clip bounds without a copy. */
        private val currentClip = Rect()

        /** The two views a zoom moves: the surface and the still drawn over it. */
        private val pictures: Array<View> by lazy { arrayOf(binding.surface, binding.still) }

        /**
         * What the retry icon does on a screen that is not the grid. The grid leaves it null: the
         * icon then clicks the tile, whose listener retries. A single-camera screen makes its tile
         * unclickable (a tap there is a swipe or a controls toggle), so it sets this instead.
         */
        var onRetry: (() -> Unit)? = null

        /** True while the dimmed Retry overlay is up; the owner routes OK to a retry then. */
        val showsRetry: Boolean get() = binding.errorOverlay.isVisible

        /**
         * The codec's account of the decoder failure behind the current error overlay
         * ([TileState.Error.detail]), or null when the overlay is up for a stream error or not up
         * at all. [showDecoderDetail] puts it in a dialog.
         */
        var errorDetail: String? = null
            private set

        /** True while the user is moving this tile: thicker border and an accent wash. */
        var lifted: Boolean = false
            set(value) {
                if (field == value) return
                field = value
                binding.focusFrame.lifted = value
            }

        /** True when the focus border is drawn: the tile has focus (and the visuals are shown) or is being moved. */
        val focusBorderVisible: Boolean get() = binding.focusFrame.borderVisible

        /**
         * Whether a focused tile draws its border. The grid turns this off on every tile after 5 s
         * without a key or pointer and back on at the next one, so a parked remote leaves a clean
         * picture; focus itself is untouched (a hidden border still belongs to the focused tile).
         */
        var focusVisualShown: Boolean
            get() = binding.focusFrame.shown
            set(value) {
                binding.focusFrame.shown = value
            }

        init {
            binding.name.visibility = GONE
            isFocusable = true
            isFocusableInTouchMode = false
            isClickable = true
            isLongClickable = true
            setBackgroundResource(R.drawable.tile_background)
            // Never false: see the class KDoc on the Android 10 hole punch.
            clipChildren = true
            // The retry icon is the tile's own click (OK on the tile retries as well), so one code
            // path reopens the stream however the user got there. The icon grows a tenth when it
            // holds focus (a pointer or accessibility can land on it) and when its tile does: the
            // D-pad never reaches the icon itself, since the tile takes focus before its
            // descendants, so this is how a D-pad user sees that OK will retry. The icon is an
            // ordinary view inside the scrim: scaling it never touches the surface.
            binding.retry.setOnClickListener { onRetry?.invoke() ?: performClick() }
            // A long press on the icon (pointer, touch, or OK held on a screen where the icon
            // itself has focus) shows the codec's words; the grid does the same for a long press
            // on the tile, which is where the D-pad is.
            binding.retry.setOnLongClickListener { showDecoderDetail() }
            binding.retry.setOnFocusChangeListener { _, _ -> updateRetryScale() }
            binding.surface.setZOrderMediaOverlay(true)
            binding.surface.holder.addCallback(
                object : SurfaceHolder.Callback {
                    override fun surfaceCreated(holder: SurfaceHolder) {
                        surfaceAlive = true
                        BurnInShift.surfaceEvent()
                        onSurface?.invoke(holder.surface)
                    }

                    override fun surfaceChanged(
                        holder: SurfaceHolder,
                        format: Int,
                        width: Int,
                        height: Int,
                    ) = BurnInShift.surfaceEvent()

                    override fun surfaceDestroyed(holder: SurfaceHolder) {
                        surfaceAlive = false
                        BurnInShift.surfaceEvent()
                        onSurface?.invoke(null)
                    }
                },
            )
            setOnHoverListener { _, event ->
                if (event.actionMasked == MotionEvent.ACTION_HOVER_ENTER && !isFocused) requestFocus()
                false
            }
        }

        /** Camera name shown in the label (when [showName]). */
        var cameraName: CharSequence
            get() = binding.name.text
            set(value) {
                binding.name.text = value
            }

        /**
         * Whether the name label is drawn while the tile shows video; off by default because the
         * feed burns the name in. While the spinner is up ([TileState.Connecting]: the first
         * load, a retry, a reconnect, a seek in a recording) or the Retry overlay is
         * ([TileState.Error]), the name is shown regardless, so the user can tell which camera it
         * is. The label follows this setting again once the picture plays.
         */
        var showName: Boolean = false
            set(value) {
                field = value
                updateNameVisibility()
            }

        /**
         * Whether the spinner and the Retry overlay bring the name label up whatever [showName]
         * says. On by default. The upright phone camera screen turns it off: it prints the name on
         * its own line under the picture at all times, so a label on the picture would repeat it.
         */
        var nameWhileNoPicture: Boolean = true
            set(value) {
                field = value
                updateNameVisibility()
            }

        /** True while [bind] last saw the spinner's or the Retry overlay's state: the name shows whatever [showName] says. */
        private var nameForced = false

        /**
         * The corner the name label sits in (Settings: Camera name position). Top left never meets
         * the live dot or the fps badge, which are at the top right.
         */
        var namePosition: NamePosition = NamePosition.DEFAULT
            set(value) {
                field = value
                val params = binding.name.layoutParams as LayoutParams
                params.gravity = gravityOf(value)
                binding.name.layoutParams = params
            }

        /** Whether the fps counter is drawn. */
        var showFrameRate: Boolean = false
            set(value) {
                field = value
                binding.fps.visibility = if (value) VISIBLE else GONE
            }

        /**
         * What the dot says: green while pictures flow at the stream's rate, a lighter green while
         * the tile shows one still a second, red while nothing recent arrived.
         */
        var liveness: TileLiveness = TileLiveness.NOT_LIVE
            set(value) {
                field = value
                binding.liveDot.backgroundTintList =
                    ColorStateList.valueOf(ContextCompat.getColor(context, dotColor(value)))
            }

        /** True while the dot is one of the two greens (pictures within the last ~2 s); setting it keeps the full green. */
        var framesFlowing: Boolean
            get() = liveness.isFlowing
            set(value) {
                liveness = if (value) TileLiveness.LIVE else TileLiveness.NOT_LIVE
            }

        /** Rendered frames per second for the counter; whole numbers read better from a couch. */
        var frameRate: Float = 0f
            set(value) {
                field = value
                binding.fps.text = resources.getString(R.string.tile_fps, Math.round(value))
            }

        /**
         * Makes [player] draw into this tile: its surface is handed over now (if it already exists)
         * and again whenever it is created or destroyed, and the player's state and frame rate are
         * mirrored onto the overlays until the returned job is cancelled. [onState] sees every state
         * too, for the owner's own bookkeeping. One place for what four screens used to repeat.
         */
        fun attachPlayer(
            player: TilePlayer,
            scope: CoroutineScope,
            onState: (TileState) -> Unit = {},
        ): Job {
            onSurface = player::attachSurface
            player.attachStillSink(this)
            // The holder's surface is invalid before creation and after destruction; only a live one is handed over.
            binding.surface.holder.surface
                ?.takeIf { it.isValid }
                ?.let(player::attachSurface)
            return scope.launch {
                launch {
                    player.state.collect { state ->
                        bind(state)
                        onState(state)
                    }
                }
                launch { player.frameRate.collect { frameRate = it } }
                launch { player.liveness.collect { liveness = it } }
            }
        }

        /** No player draws here any more: surface events go nowhere. */
        fun detachPlayer() {
            onSurface = null
        }

        /**
         * Shows the spinner, the Retry overlay or neither for [state]. Idempotent: no view is
         * recreated. A thumbnail stays up only while the tile is in keyframe mode; a live picture or
         * a spinner must not be hidden behind the last still.
         */
        fun bind(state: TileState) {
            binding.spinner.visibility = if (state == TileState.Connecting) VISIBLE else GONE
            if (state != TileState.Keyframe) binding.still.visibility = GONE
            if (state is TileState.Error) {
                binding.errorMessage.text = state.message
                binding.errorOverlay.visibility = VISIBLE
                errorDetail = state.detail
            } else {
                binding.errorOverlay.visibility = GONE
                errorDetail = null
            }
            nameForced = state == TileState.Connecting || state is TileState.Error
            updateNameVisibility()
            updateRetryScale()
        }

        /** The name is drawn when the setting says so, and always under the spinner or over a Retry overlay. */
        private fun updateNameVisibility() {
            binding.name.visibility = if (showName || (nameForced && nameWhileNoPicture)) VISIBLE else GONE
        }

        /**
         * Opens a small dialog with [errorDetail] (the codec name, error code and diagnostic text of
         * the decoder failure), selectable so it can be copied where there is a clipboard and
         * readable enough to photograph where there is not; OK closes it. Returns false, and shows
         * nothing, while the tile has no decoder detail to show, so a long press can fall through
         * to whatever else the owner does with one.
         */
        fun showDecoderDetail(): Boolean {
            val detail = errorDetail ?: return false
            val dialog =
                AlertDialog
                    .Builder(context)
                    .setTitle(R.string.tile_decoder_detail_title)
                    .setMessage(detail)
                    .setPositiveButton(android.R.string.ok, null)
                    .show()
            // Selectable after show(): a selectable TextView is focusable, and the dialog gave its
            // initial focus to the OK button while the message was still plain text, so on a TV the
            // first OK press closes the dialog instead of landing on the text (GridNavigationTest).
            dialog.findViewById<TextView>(android.R.id.message)?.setTextIsSelectable(true)
            return true
        }

        /**
         * Draws the picture (the surface, and the still over it) enlarged [scale] times from the
         * tile's top-left corner and shifted by [translationX], [translationY] pixels, for the
         * phone camera screen's zoom. The name, dot, counter, spinner and Retry overlay are not
         * touched. A scale does not change the surface's size, so the surface is neither changed
         * nor recreated and the decoder keeps running. Scale 1 and no shift is the picture as the
         * grid draws it.
         *
         * The enlarged picture must stay inside the tile, which takes three things:
         * - Each picture view gets clip bounds that are the tile's rectangle in its own
         *   coordinates, rounded outward to whole pixels, so up to Android 11 the surface's hole
         *   punch clears the tile and at most a few pixels round it, whatever the ancestors clip.
         *   The tile's own clip trims those few pixels.
         * - The window is opaque everywhere else, so the part of the surface outside the tile
         *   stays covered: the surface is below the window.
         * - [gatherTransparentRegion] keeps the surface's transparent-region hint inside the tile.
         *   A `SurfaceView` reports its unscaled size at its shifted position, which would tell
         *   older compositors to show the surface through the window above and left of the tile.
         */
        fun setPictureTransform(
            scale: Float,
            translationX: Float,
            translationY: Float,
        ) {
            val transformed = scale != 1f || translationX != 0f || translationY != 0f
            pictureTransformed = transformed
            val clip =
                if (!transformed || width == 0 || height == 0) {
                    null
                } else {
                    pictureClip.apply {
                        set(
                            floor(-translationX / scale).toInt(),
                            floor(-translationY / scale).toInt(),
                            ceil((width - translationX) / scale).toInt(),
                            ceil((height - translationY) / scale).toInt(),
                        )
                    }
                }
            for (picture in pictures) {
                val current = if (picture.getClipBounds(currentClip)) currentClip else null
                if (current != clip) picture.clipBounds = clip
                if (picture.scaleX == scale &&
                    picture.translationX == translationX &&
                    picture.translationY == translationY
                ) {
                    continue
                }
                picture.pivotX = 0f
                picture.pivotY = 0f
                picture.scaleX = scale
                picture.scaleY = scale
                picture.translationX = translationX
                picture.translationY = translationY
            }
        }

        /**
         * The window's transparent-region hint, which the window gathers after a layout: while the
         * picture is zoomed, whatever the children add outside the tile is taken back out (see
         * [setPictureTransform]). At 1x nothing changes.
         */
        override fun gatherTransparentRegion(region: Region?): Boolean {
            if (region == null || !pictureTransformed) return super.gatherTransparentRegion(region)
            val before = Region(region)
            val opaque = super.gatherTransparentRegion(region)
            getLocationInWindow(windowLocation)
            val tile =
                Rect(windowLocation[0], windowLocation[1], windowLocation[0] + width, windowLocation[1] + height)
            val addedOutside = Region(region)
            addedOutside.op(before, Region.Op.DIFFERENCE)
            addedOutside.op(tile, Region.Op.DIFFERENCE)
            region.op(addedOutside, Region.Op.DIFFERENCE)
            return opaque
        }

        /** The icon is scaled while it, or its tile with the icon showing, holds focus. */
        private fun updateRetryScale() {
            val grown = binding.retry.isFocused || (isFocused && showsRetry)
            val scale = if (grown) RETRY_FOCUS_SCALE else 1f
            binding.retry.scaleX = scale
            binding.retry.scaleY = scale
        }

        override val stillWidth: Int get() = width.coerceAtMost(STILL_MAX_WIDTH)

        override val stillHeight: Int get() = if (width == 0) 0 else height * stillWidth / width

        /** On the pool's thread: paints the back bitmap, then swaps it in on the main thread. */
        override fun onStill(
            pixels: IntArray,
            width: Int,
            height: Int,
        ) {
            val target =
                backStill?.takeIf { it.width == width && it.height == height }
                    ?: createBitmap(width, height, Bitmap.Config.RGB_565)
            target.setPixels(pixels, 0, width, 0, 0, width, height)
            // Not View.post: that waits for the view to be attached to a window, and a decoded
            // picture that arrives a moment before attachment must still be shown.
            mainThread.post {
                backStill = frontStill
                frontStill = target
                binding.still.setImageBitmap(target)
                binding.still.visibility = VISIBLE
            }
        }

        override fun onFocusChanged(
            gainFocus: Boolean,
            direction: Int,
            previouslyFocusedRect: android.graphics.Rect?,
        ) {
            super.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
            binding.focusFrame.focused = gainFocus
            updateRetryScale()
        }

        /** The `layout_gravity` of the name label for [position]. */
        private fun gravityOf(position: NamePosition): Int = when (position) {
            NamePosition.TOP_LEFT -> Gravity.START or Gravity.TOP
            NamePosition.BOTTOM_LEFT -> Gravity.START or Gravity.BOTTOM
            NamePosition.BOTTOM_RIGHT -> Gravity.END or Gravity.BOTTOM
        }

        /** The dot's colour resource for [liveness]. */
        private fun dotColor(liveness: TileLiveness): Int = when (liveness) {
            TileLiveness.LIVE -> R.color.live_dot_flowing
            TileLiveness.AT_ONE_FPS -> R.color.live_dot_one_fps
            TileLiveness.NOT_LIVE -> R.color.live_dot_stalled
        }

        /** Sizes. */
        companion object {
            /** Thumbnails are never wider than this: a 480-wide still of a 960x480 stream is plenty for a tile. */
            const val STILL_MAX_WIDTH: Int = 480

            /** The retry icon grows this much while it, or its tile with the icon up, holds focus. */
            const val RETRY_FOCUS_SCALE: Float = 1.1f
        }
    }
