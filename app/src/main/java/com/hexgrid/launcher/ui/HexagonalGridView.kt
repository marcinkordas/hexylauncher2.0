package com.hexgrid.launcher.ui

import android.animation.PropertyValuesHolder
import android.animation.TimeInterpolator
import android.animation.ValueAnimator
import android.content.ClipData
import android.content.ClipDescription
import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.OverScroller
import androidx.core.animation.doOnEnd
import com.hexgrid.launcher.data.AppInfo
import com.hexgrid.launcher.domain.AppSorter
import com.hexgrid.launcher.domain.HexCoordinate
import com.hexgrid.launcher.domain.HexGridCalculator
import com.hexgrid.launcher.util.ColorExtractor
import com.hexgrid.launcher.util.SettingsManager
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

// Fisheye: normalised distance from the screen centre where shrinking starts / bottoms out
private const val FISHEYE_START = 0.6f
private const val FISHEYE_END = 1.1f
private const val FISHEYE_MIN_SCALE = 0.5f
private const val LABEL_MIN_SCALE = 0.8f
private const val PRESS_SCALE = 0.9f
// Elastic scroll: drag speed past an edge, and how far past it the grid may stretch (× hexRadius)
private const val RUBBER_BAND = 0.35f
private const val OVERSCROLL_RATIO = 1.2f
private const val FLING_OVERSHOOT_RATIO = 0.5f

// Process-wide: fold/unfold recreates MainActivity (Samsung config bit, not suppressible via
// configChanges), and replaying the 600 ms pop-in on every fold made the grid feel slow.
private var radialIntroPlayed = false

class HexagonalGridView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {
    
    private var hexRadius = 96f
    private var calculator = HexGridCalculator(hexRadius)
    private var apps: List<AppInfo> = emptyList()
    private var hexPositions: List<HexCoordinate> = emptyList()
    
    private var iconSizeMultiplier = 1.0f
    private var iconPadding = 12f
    private var showOutline = true
    private var showLabels = true
    private var showNotificationGlow = true
    private var outlineWidth = 1.5f
    private var unifiedBucketColors = false
    private var cornerRadius = 0f
    private var tileTransparency = 50 // 0-100
    
    private var offsetX = 0f
    private var offsetY = 0f
    
    private var minOffsetX = 0f
    private var maxOffsetX = 0f
    private var minOffsetY = 0f
    private var maxOffsetY = 0f
    
    // Path for filling (may be smaller if outline off)
    private val fillPath = Path()
    // Path for stroking (always full size)
    private val strokePath = Path()
    
    private val hexPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        isFilterBitmap = true
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
    }
    // Perf: replaces textPaint.setShadowLayer(3f, 0f, 1f, BLACK) — a blurred shadow per glyph
    // per frame. A crisp 1px-offset dark copy keeps labels legible on light wallpapers at a
    // fraction of the cost (no blur pass). textSize is kept in sync with textPaint.
    private val textShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK
        alpha = 170
        textAlign = Paint.Align.CENTER
    }
    private val labelShadowOffset = 1.5f
    private val whitePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        alpha = 70
        style = Paint.Style.FILL
    }
    private val emptyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.TRANSPARENT
        alpha = 0
        style = Paint.Style.FILL
    }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    // Glow gradient is centered at the origin (canvas is translated per hex), so one instance
    // serves every hex; rebuilt only when hexRadius changes.
    private var glowGradientRadius = -1f

    // Reusable per-frame scratch objects (avoid allocations in onDraw).
    private val drawPoint = PointF()
    private val placementRect = RectF()
    // Truncated labels, parallel to [apps]; rebuilt in setApps instead of per frame.
    private var displayLabels: List<String> = emptyList()
    
    private var animationProgress = 1f
    private var animator: ValueAnimator? = null
    private var centerAnimator: ValueAnimator? = null
    
    private val scroller = OverScroller(context).apply {
        setFriction(0.05f)
    }
    
    private var tappedIndex = -1
    private var tapBrightness = 0f
    private var tapAnimator: ValueAnimator? = null

    // Press feedback: the touched tile shrinks while held and springs back on release
    private var pressedIndex = -1
    private var pressScale = 1f
    private var pressAnimator: ValueAnimator? = null
    private var pressReleasing = false

    private var fisheyeEdges = true
    private var elasticScroll = true
    private val screenLoc = IntArray(2)
    
    private var onAppClickListener: ((AppInfo, Rect) -> Unit)? = null
    private var onAppLongClickListener: ((AppInfo, Float, Float) -> Unit)? = null

    // Widget support — scroll sync
    var onScrollChanged: ((offsetX: Float, offsetY: Float) -> Unit)? = null

    /**
     * Edit Mode entry point — fires when user long-presses a hex cell that has no app or widget.
     * The HexCoordinate parameter is reserved for future "add widget here" placement use.
     */
    var onEmptyAreaLongPress: ((HexCoordinate) -> Unit)? = null

    // Widget support — occupied cells (positions to skip when laying out app icons)
    private var occupiedCells: Set<HexCoordinate> = emptySet()

    // Widget support — placement mode
    private var isPlacementMode = false
    private var placementPreviewHex: HexCoordinate? = null
    private var pendingWidgetWidthPx = 0
    private var pendingWidgetHeightPx = 0
    var onPlacementConfirmed: ((HexCoordinate) -> Unit)? = null
    var onPlacementCancelled: (() -> Unit)? = null

    val isInPlacementMode: Boolean get() = isPlacementMode

    private val placementPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#8064C8FF")
        style = Paint.Style.FILL
    }
    private val placementStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF64C8FF")
        style = Paint.Style.STROKE
        strokeWidth = 3f
    }

    private val gestureDetector = GestureDetector(context, GestureListener())

    // Pinch-to-zoom: scaleFactor < 1 = pinch in (smaller hex_radius, more icons fit);
    // scaleFactor > 1 = spread (larger). Mid-gesture we mutate hexRadius locally + recompute
    // for instant feedback; we only persist the final value via SettingsManager on onScaleEnd
    // so the prefs listener doesn't fire 60×/sec during the pinch.
    private var pinchStartRadius = hexRadius
    private val scaleDetector = ScaleGestureDetector(context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                pinchStartRadius = hexRadius
                return true
            }
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val newRadius = (pinchStartRadius * detector.scaleFactor)
                    .coerceIn(SettingsManager.MIN_HEX_RADIUS, SettingsManager.MAX_HEX_RADIUS)
                if (newRadius != hexRadius) applyHexRadiusInteractive(newRadius)
                return true
            }
            override fun onScaleEnd(detector: ScaleGestureDetector) {
                SettingsManager.setHexRadius(context, hexRadius)
            }
        })

    /**
     * Mid-pinch update: mutate hexRadius and recompute everything that depends on it
     * (calculator, text size, hex paths, spiral positions, scroll bounds) without going
     * through SharedPreferences. Avoids prefs-listener feedback loops at 60fps.
     */
    private fun applyHexRadiusInteractive(newRadius: Float) {
        hexRadius = newRadius
        val orientation = when (SettingsManager.getHexOrientation(context)) {
            SettingsManager.HexOrientation.POINTY_TOP -> HexGridCalculator.Orientation.POINTY_TOP
            SettingsManager.HexOrientation.FLAT_TOP   -> HexGridCalculator.Orientation.FLAT_TOP
        }
        calculator = HexGridCalculator(hexRadius, orientation)
        textPaint.textSize = hexRadius * 0.16f
        textShadowPaint.textSize = textPaint.textSize
        precomputeHexPaths()
        hexPositions = calculator.generateSpiralCoordinates(maxOf(25, (apps.size / 6) + 5), occupiedCells)
        updateScrollBounds()
        invalidate()
    }
    
    init {
        // Perf: no LAYER_TYPE_HARDWARE here. Content changes every scroll frame, so a
        // full-screen offscreen layer was re-rendered each frame anyway (extra pass + texture
        // memory) and nothing animates this view's alpha/transform.
        setBackgroundColor(Color.TRANSPARENT)
        loadSettings()
        hexPositions = calculator.generateSpiralCoordinates(200) // Support more apps
        precomputeHexPaths()
    }
    
    private fun precomputeHexPaths() {
        strokePath.reset()
        fillPath.reset()
        
        val settingsOrientation = SettingsManager.getHexOrientation(context)
        val orientation = when (settingsOrientation) {
            SettingsManager.HexOrientation.POINTY_TOP -> HexGridCalculator.Orientation.POINTY_TOP
            SettingsManager.HexOrientation.FLAT_TOP -> HexGridCalculator.Orientation.FLAT_TOP
        }
        
        // If outline OFF, we shrink the fill path to create a gap (transparency)
        // Gap size is proportional to outlineWidth or a default if outlineWidth is 0
        val gap = if (!showOutline) (if(outlineWidth > 0) outlineWidth * 2 else 4f) else 0f
        val fillRadius = hexRadius - gap
        
        generateHexPath(strokePath, hexRadius, orientation)
        generateHexPath(fillPath, fillRadius, orientation)
    }
    
    private fun generateHexPath(path: Path, radius: Float, orientation: HexGridCalculator.Orientation) {
        path.reset()
        when (orientation) {
            HexGridCalculator.Orientation.POINTY_TOP -> {
                for (i in 0 until 6) {
                    val angle = Math.toRadians((60.0 * i - 30.0)).toFloat()
                    val x = radius * cos(angle)
                    val y = radius * sin(angle)
                    if (i == 0) path.moveTo(x, y)
                    else path.lineTo(x, y)
                }
            }
            HexGridCalculator.Orientation.FLAT_TOP -> {
                for (i in 0 until 6) {
                    val angle = Math.toRadians((60.0 * i)).toFloat()
                    val x = radius * cos(angle)
                    val y = radius * sin(angle)
                    if (i == 0) path.moveTo(x, y)
                    else path.lineTo(x, y)
                }
            }
        }
        path.close()
    }
    
    private fun loadSettings() {
        hexRadius = SettingsManager.getHexRadius(context)
        iconSizeMultiplier = SettingsManager.getIconSizeMultiplier(context)
        iconPadding = SettingsManager.getIconPadding(context)
        showOutline = SettingsManager.getShowOutline(context)
        showLabels = SettingsManager.getShowLabels(context)
        showNotificationGlow = SettingsManager.getShowNotificationGlow(context)
        outlineWidth = SettingsManager.getOutlineWidth(context)
        unifiedBucketColors = SettingsManager.getUnifiedBucketColors(context)
        cornerRadius = SettingsManager.getCornerRadius(context)
        tileTransparency = SettingsManager.getTileTransparency(context)
        fisheyeEdges = SettingsManager.getFisheyeEdges(context)
        elasticScroll = SettingsManager.getElasticScroll(context)
        
        // Apply corner rounding effect to paints
        val cornerEffect = if (cornerRadius > 0) android.graphics.CornerPathEffect(cornerRadius) else null
        hexPaint.pathEffect = cornerEffect
        whitePaint.pathEffect = cornerEffect
        
        val orientation = SettingsManager.getHexOrientation(context)
        val orientationEnum = when (orientation) {
            SettingsManager.HexOrientation.POINTY_TOP -> HexGridCalculator.Orientation.POINTY_TOP
            SettingsManager.HexOrientation.FLAT_TOP -> HexGridCalculator.Orientation.FLAT_TOP
        }
        
        calculator = HexGridCalculator(hexRadius, orientationEnum)
        textPaint.textSize = hexRadius * 0.16f
        textShadowPaint.textSize = textPaint.textSize
        precomputeHexPaths()
    }
    
    fun refreshSettings() {
        loadSettings()
        // Regenerate spiral to match new calculator settings if needed
        hexPositions = calculator.generateSpiralCoordinates(maxOf(25, (apps.size / 6) + 5), occupiedCells)
        updateScrollBounds()
        invalidate()
    }
    
    fun setApps(appList: List<AppInfo>, centerOnChange: Boolean = false) {
        if (apps != appList) {
            apps = appList
            displayLabels = appList.map { truncateLabel(it.label) }
            hexPositions = calculator.generateSpiralCoordinates(maxOf(25, (apps.size / 6) + 5), occupiedCells)
            updateScrollBounds()
            invalidate() // Always redraw — prevents freeze when already at center (animateToOrigin early-returns)
            when {
                centerOnChange -> animateToOrigin()
                !radialIntroPlayed -> { startRadialAnimation(); radialIntroPlayed = true }
                else -> animateToOrigin() // clear search / install / uninstall: scroll to center, no pop-in flash
            }
        }
    }
    
    fun scrollToOrigin() {
        offsetX = 0f
        offsetY = 0f
        onScrollChanged?.invoke(0f, 0f)
        invalidate()
    }
    
    fun animateToOrigin() {
        if (offsetX == 0f && offsetY == 0f) return
        
        centerAnimator?.cancel()
        
        val startX = offsetX
        val startY = offsetY
        
        centerAnimator = ValueAnimator.ofPropertyValuesHolder(
            PropertyValuesHolder.ofFloat("x", startX, 0f),
            PropertyValuesHolder.ofFloat("y", startY, 0f)
        ).apply {
            duration = 600
            interpolator = DecelerateInterpolator(2.0f)
            addUpdateListener { anim ->
                offsetX = anim.getAnimatedValue("x") as Float
                offsetY = anim.getAnimatedValue("y") as Float
                onScrollChanged?.invoke(offsetX, offsetY)
                invalidate()
            }
            start()
        }
    }
    
    private fun updateScrollBounds() {
        if (apps.isEmpty() || hexPositions.isEmpty()) return
        
        val lastIndex = minOf(apps.size - 1, hexPositions.size - 1)
        var minX = 0f
        var maxX = 0f
        var minY = 0f
        var maxY = 0f
        
        for (i in 0..lastIndex) {
            val hex = hexPositions[i]
            val pos = calculator.hexToPixel(hex, 0f, 0f)
            minX = minOf(minX, pos.x)
            maxX = maxOf(maxX, pos.x)
            minY = minOf(minY, pos.y)
            maxY = maxOf(maxY, pos.y)
        }
        
        minOffsetX = -(maxX + hexRadius * 2)
        maxOffsetX = -minX + hexRadius * 2
        minOffsetY = -(maxY + hexRadius * 2)
        maxOffsetY = -minY + hexRadius * 2
    }
    
    private fun startRadialAnimation() {
        animator?.cancel()
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 600
            interpolator = OvershootInterpolator(0.8f)
            addUpdateListener { anim ->
                animationProgress = anim.animatedValue as Float
                invalidate()
            }
            start()
        }
    }
    
    /** [listener] receives the tapped tile's on-screen bounds, for the launch-from-icon animation. */
    fun setOnAppClick(listener: (AppInfo, Rect) -> Unit) {
        onAppClickListener = listener
    }
    
    fun setOnAppLongClick(listener: (AppInfo, Float, Float) -> Unit) {
        onAppLongClickListener = listener
    }

    fun setOccupiedCells(cells: Set<HexCoordinate>) {
        occupiedCells = cells
        hexPositions = calculator.generateSpiralCoordinates(maxOf(25, (apps.size / 6) + 5), occupiedCells)
        updateScrollBounds()
        invalidate()
    }

    fun enterPlacementMode(widthPx: Int, heightPx: Int) {
        isPlacementMode = true
        pendingWidgetWidthPx = widthPx
        pendingWidgetHeightPx = heightPx
        placementPreviewHex = HexCoordinate.ORIGIN
        invalidate()
    }

    fun exitPlacementMode() {
        isPlacementMode = false
        placementPreviewHex = null
        invalidate()
    }

    override fun computeScroll() {
        super.computeScroll()
        if (scroller.computeScrollOffset()) {
            val over = overscrollLimit()
            offsetX = scroller.currX.toFloat().coerceIn(minOffsetX - over, maxOffsetX + over)
            offsetY = scroller.currY.toFloat().coerceIn(minOffsetY - over, maxOffsetY + over)
            onScrollChanged?.invoke(offsetX, offsetY)
            invalidate()
        }
    }
    
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        
        val centerX = width / 2f + offsetX
        val centerY = height / 2f + offsetY
        
        // Draw notification glows
        if (showNotificationGlow) {
            drawNotificationGlows(canvas, centerX, centerY)
        }
        
        apps.forEachIndexed { index, app ->
            if (index >= hexPositions.size) return@forEachIndexed
            
            val hex = hexPositions[index]
            val pos = calculator.hexToPixelInto(hex, centerX, centerY, drawPoint)
            
            // Cull off-screen
            if (pos.x < -hexRadius * 2 || pos.x > width + hexRadius * 2 ||
                pos.y < -hexRadius * 2 || pos.y > height + hexRadius * 2) {
                return@forEachIndexed
            }
            
            val ring = hex.ring
            val ringProgress = ((animationProgress * 15) - ring * 0.8f).coerceIn(0f, 1f)
            val isPlaceholder = AppSorter.isPlaceholder(app)
            
            if (ringProgress > 0f) {
                val edgeScale = fisheyeScale(pos.x, pos.y)
                val tileScale = ringProgress * edgeScale * (if (index == pressedIndex) pressScale else 1f)
                canvas.save()
                canvas.translate(pos.x, pos.y)
                canvas.scale(tileScale, tileScale)
                
                if (isPlaceholder) {
                    canvas.drawPath(fillPath, emptyPaint)
                } else {
                    val brightness = if (index == tappedIndex) tapBrightness else 0f
                    
                    if (index < 7) {
                        drawInnerHexagon(canvas, brightness)
                    } else {
                        val colorToUse = if (unifiedBucketColors && app.colorBucket in ColorExtractor.BUCKET_COLORS.indices) {
                            ColorExtractor.BUCKET_COLORS[app.colorBucket]
                        } else {
                            app.dominantColor
                        }
                        drawHexagonAtOrigin(canvas, colorToUse, brightness)
                    }
                    
                    // When labels shown, offset icon up to center the icon+label unit
                    val iconOffset = if (showLabels) -hexRadius * 0.12f else 0f
                    drawIconAtOrigin(canvas, app, iconOffset)
                }
                
                canvas.restore()
                
                if (showLabels && ringProgress >= 1f && !isPlaceholder && edgeScale >= LABEL_MIN_SCALE) {
                    // Position label closer to icon for visual balance
                    val labelY = pos.y + hexRadius * 0.55f * edgeScale
                    val label = displayLabels.getOrElse(index) { truncateLabel(app.label) }
                    if (edgeScale < 1f) {
                        canvas.save()
                        canvas.scale(edgeScale, edgeScale, pos.x, labelY)
                        drawLabelAt(canvas, pos.x, labelY, label)
                        canvas.restore()
                    } else {
                        drawLabelAt(canvas, pos.x, labelY, label)
                    }
                }
            }
        }

        if (isPlacementMode) {
            drawPlacementOverlay(canvas)
        }
    }

    /** 1 in the central zone, easing down to [FISHEYE_MIN_SCALE] past the screen edge. */
    private fun fisheyeScale(x: Float, y: Float): Float {
        if (!fisheyeEdges || width == 0 || height == 0) return 1f
        val nx = (x - width / 2f) / (width / 2f)
        val ny = (y - height / 2f) / (height / 2f)
        val d = sqrt(nx * nx + ny * ny)
        if (d <= FISHEYE_START) return 1f
        val t = ((d - FISHEYE_START) / (FISHEYE_END - FISHEYE_START)).coerceIn(0f, 1f)
        val eased = t * t * (3f - 2f * t)
        return 1f - (1f - FISHEYE_MIN_SCALE) * eased
    }

    private fun overscrollLimit(): Float = if (elasticScroll) hexRadius * OVERSCROLL_RATIO else 0f

    private fun isOverscrolled(): Boolean =
        offsetX < minOffsetX || offsetX > maxOffsetX || offsetY < minOffsetY || offsetY > maxOffsetY

    /** One axis of a drag: full speed inside the bounds, rubber-band resistance when pulling past them. */
    private fun dragAxis(current: Float, delta: Float, min: Float, max: Float): Float {
        val next = current - delta
        if (!elasticScroll) return next.coerceIn(min, max)
        val outward = (next > max && next > current) || (next < min && next < current)
        val moved = if (outward) current - delta * RUBBER_BAND else next
        val over = overscrollLimit()
        return moved.coerceIn(min - over, max + over)
    }

    private fun springBackIfNeeded() {
        if (!elasticScroll || !scroller.isFinished || !isOverscrolled()) return
        scroller.springBack(
            offsetX.toInt(), offsetY.toInt(),
            minOffsetX.toInt(), maxOffsetX.toInt(),
            minOffsetY.toInt(), maxOffsetY.toInt()
        )
        postInvalidateOnAnimation()
    }

    private fun tileBoundsOnScreen(index: Int): Rect {
        val pos = calculator.hexToPixelInto(hexPositions[index], width / 2f + offsetX, height / 2f + offsetY, drawPoint)
        val r = hexRadius * fisheyeScale(pos.x, pos.y)
        getLocationOnScreen(screenLoc)
        val left = screenLoc[0] + pos.x - r
        val top = screenLoc[1] + pos.y - r
        return Rect(left.toInt(), top.toInt(), (left + 2 * r).toInt(), (top + 2 * r).toInt())
    }

    private fun pressTile(index: Int) {
        // Cancel first: a cancelled release animation runs its end action, which clears pressedIndex
        pressAnimator?.cancel()
        pressedIndex = index
        animatePressTo(PRESS_SCALE, 90, DecelerateInterpolator(), null)
    }

    private fun releasePress() {
        // Called on every scroll event too; restarting would cut the spring-back short
        if (pressedIndex < 0 || pressReleasing) return
        pressReleasing = true
        animatePressTo(1f, 240, OvershootInterpolator(3f)) {
            pressedIndex = -1
            pressReleasing = false
        }
    }

    private fun animatePressTo(target: Float, ms: Long, interp: TimeInterpolator, onEnd: (() -> Unit)?) {
        pressAnimator?.cancel()
        pressAnimator = ValueAnimator.ofFloat(pressScale, target).apply {
            duration = ms
            interpolator = interp
            addUpdateListener { anim ->
                pressScale = anim.animatedValue as Float
                invalidate()
            }
            if (onEnd != null) doOnEnd { onEnd() }
            start()
        }
    }

    private fun drawPlacementOverlay(canvas: Canvas) {
        val previewHex = placementPreviewHex ?: return
        val centerX = width / 2f + offsetX
        val centerY = height / 2f + offsetY
        val pos = calculator.hexToPixelInto(previewHex, centerX, centerY, drawPoint)
        val halfW = pendingWidgetWidthPx / 2f
        val halfH = pendingWidgetHeightPx / 2f
        placementRect.set(pos.x - halfW, pos.y - halfH, pos.x + halfW, pos.y + halfH)
        canvas.drawRoundRect(placementRect, 12f, 12f, placementPaint)
        canvas.drawRoundRect(placementRect, 12f, 12f, placementStrokePaint)
    }
    
    private fun drawNotificationGlows(canvas: Canvas, centerX: Float, centerY: Float) {
        val glowRadius = hexRadius * 1.3f
        if (glowRadius != glowGradientRadius) {
            glowPaint.shader = RadialGradient(
                0f, 0f, glowRadius,
                intArrayOf(
                    Color.argb(80, 255, 200, 100),
                    Color.argb(40, 255, 150, 50),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0.3f, 0.7f, 1.0f),
                Shader.TileMode.CLAMP
            )
            glowGradientRadius = glowRadius
        }

        val limit = minOf(apps.size, hexPositions.size)
        for (index in 0 until limit) {
            val app = apps[index]
            if (app.notificationCount <= 0 || AppSorter.isPlaceholder(app)) continue
            val pos = calculator.hexToPixelInto(hexPositions[index], centerX, centerY, drawPoint)
            // Same off-screen cull as the main pass
            if (pos.x < -glowRadius || pos.x > width + glowRadius ||
                pos.y < -glowRadius || pos.y > height + glowRadius) continue

            canvas.save()
            canvas.translate(pos.x, pos.y)
            canvas.drawCircle(0f, 0f, glowRadius, glowPaint)
            canvas.restore()
        }
    }
    
    private fun drawInnerHexagon(canvas: Canvas, brightness: Float) {
        // Use tileTransparency (0-100) to control base alpha
        val baseAlpha = (tileTransparency * 2.55 * 0.5).toInt() // Max ~127 at 100%
        whitePaint.alpha = (baseAlpha + brightness * 50).toInt().coerceIn(0, 255)
        
        // Always draw fill using fillPath (which handles gap if needed)
        canvas.drawPath(fillPath, whitePaint)
        
        if (showOutline) {
            hexPaint.color = Color.WHITE
            hexPaint.alpha = (80 + brightness * 40).toInt()
            hexPaint.style = Paint.Style.STROKE
            hexPaint.strokeWidth = outlineWidth
            canvas.drawPath(strokePath, hexPaint)
        }
    }
    
    private fun drawHexagonAtOrigin(canvas: Canvas, color: Int, brightness: Float) {
        hexPaint.color = color
        // Use tileTransparency (0-100) to control base alpha
        val baseAlpha = (tileTransparency * 2.55 * 0.5).toInt() // Max ~127 at 100%
        hexPaint.alpha = (baseAlpha + brightness * 80).toInt().coerceIn(0, 255)
        hexPaint.style = Paint.Style.FILL
        
        // Draw fill using fillPath
        canvas.drawPath(fillPath, hexPaint)
        
        if (showOutline) {
            hexPaint.color = Color.WHITE
            hexPaint.alpha = (60 + brightness * 60).toInt()
            hexPaint.style = Paint.Style.STROKE
            hexPaint.strokeWidth = outlineWidth
            canvas.drawPath(strokePath, hexPaint)
        }
    }
    
    private fun drawIconAtOrigin(canvas: Canvas, app: AppInfo, yOffset: Float) {
        val baseIconSize = hexRadius * 1.1f
        val maxSize = (baseIconSize * iconSizeMultiplier - iconPadding * 2).toInt()

        // Preserve aspect ratio
        val intrinsicW = app.icon.intrinsicWidth
        val intrinsicH = app.icon.intrinsicHeight

        val scale = if (intrinsicW > 0 && intrinsicH > 0) {
            minOf(maxSize.toFloat() / intrinsicW, maxSize.toFloat() / intrinsicH)
        } else 1f

        val width = (intrinsicW * scale).toInt().coerceAtLeast(1)
        val height = (intrinsicH * scale).toInt().coerceAtLeast(1)
        val halfW = width / 2
        val halfH = height / 2

        app.icon.setBounds(-halfW, -halfH + yOffset.toInt(), halfW, halfH + yOffset.toInt())
        app.icon.draw(canvas)
    }
    
    private fun truncateLabel(label: String): String {
        val maxChars = 9
        return if (label.length > maxChars) label.take(maxChars - 1) + "…" else label
    }

    private fun drawLabelAt(canvas: Canvas, x: Float, y: Float, displayLabel: String) {
        canvas.drawText(displayLabel, x, y + labelShadowOffset, textShadowPaint)
        canvas.drawText(displayLabel, x, y, textPaint)
    }
    
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (isPlacementMode) {
            when (event.action) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                    val centerX = width / 2f + offsetX
                    val centerY = height / 2f + offsetY
                    placementPreviewHex = calculator.pixelToHex(event.x, event.y, centerX, centerY)
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    placementPreviewHex?.let { hex ->
                        if (hex !in occupiedCells) onPlacementConfirmed?.invoke(hex)
                    }
                    return true
                }
                MotionEvent.ACTION_CANCEL -> {
                    onPlacementCancelled?.invoke()
                    return true
                }
            }
            return true
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                scroller.forceFinished(true)
                centerAnimator?.cancel()
                val index = findAppIndexAt(event.x, event.y)
                if (index in apps.indices && !AppSorter.isPlaceholder(apps[index])) pressTile(index)
            }
            MotionEvent.ACTION_POINTER_DOWN -> releasePress()
        }
        scaleDetector.onTouchEvent(event)
        // Suppress single-finger gestures while a 2-finger pinch is active so the user
        // doesn't accidentally trigger scroll/long-press during the zoom.
        if (scaleDetector.isInProgress) return true
        val handled = gestureDetector.onTouchEvent(event) || super.onTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            releasePress()
            // Runs after the detector, so a fling that was just started takes precedence
            springBackIfNeeded()
        }
        return handled
    }
    
    private inner class GestureListener : GestureDetector.SimpleOnGestureListener() {
        
        override fun onSingleTapUp(e: MotionEvent): Boolean {
            val index = findAppIndexAt(e.x, e.y)
            if (index >= 0 && index < apps.size) {
                val app = apps[index]
                if (!AppSorter.isPlaceholder(app)) {
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    startTapAnimation(index)
                    onAppClickListener?.invoke(app, tileBoundsOnScreen(index))
                }
            }
            return true
        }
        
        override fun onLongPress(e: MotionEvent) {
            if (isInPlacementMode) return
            // The context menu popup may swallow ACTION_UP, which would leave the tile shrunk
            releasePress()

            val index = findAppIndexAt(e.x, e.y)
            if (index >= 0 && index < apps.size) {
                val app = apps[index]
                if (!AppSorter.isPlaceholder(app)) {
                    // Start system drag-and-drop
                    // val item = android.content.ClipData.Item(app.packageName)
                    // val dragData = android.content.ClipData(
                    //     app.label,
                    //     arrayOf(android.content.ClipDescription.MIMETYPE_TEXT_PLAIN),
                    //     item
                    // )

                    // val shadow = android.view.View.DragShadowBuilder(this@HexagonalGridView)
                    // @Suppress("DEPRECATION")
                    // startDrag(dragData, shadow, null, 0)
                    performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                    onAppLongClickListener?.invoke(app, e.x, e.y)
                }
                return
            }

            val centerX = width / 2f + offsetX
            val centerY = height / 2f + offsetY
            val coord = calculator.pixelToHex(e.x, e.y, centerX, centerY)

            // Widget-occupied cells: explicit no-op (spec §6 "this branch is explicit, not silent").
            // The widget's own AppWidgetHostView handles long-press internally for move/resize;
            // the launcher must not steal that gesture or fire the empty-area callback over a widget.
            if (coord in occupiedCells) return

            performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
            onEmptyAreaLongPress?.invoke(coord)
        }
        
        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            releasePress()
            offsetX = dragAxis(offsetX, dx, minOffsetX, maxOffsetX)
            offsetY = dragAxis(offsetY, dy, minOffsetY, maxOffsetY)
            onScrollChanged?.invoke(offsetX, offsetY)
            invalidate()
            return true
        }
        
        override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
            val responsiveVelocityX = (velocityX * 0.5f).toInt()
            val responsiveVelocityY = (velocityY * 0.5f).toInt()
            
            // With elastic scroll the fling may overshoot an edge and bounce back
            val overshoot = if (elasticScroll) (hexRadius * FLING_OVERSHOOT_RATIO).toInt() else 0
            scroller.fling(
                offsetX.toInt(), offsetY.toInt(),
                responsiveVelocityX, responsiveVelocityY,
                minOffsetX.toInt(), maxOffsetX.toInt(),
                minOffsetY.toInt(), maxOffsetY.toInt(),
                overshoot, overshoot
            )
            invalidate()
            return true
        }
        
        override fun onDown(e: MotionEvent): Boolean = true
    }
    
    private fun startTapAnimation(index: Int) {
        tappedIndex = index
        tapAnimator?.cancel()
        tapAnimator = ValueAnimator.ofFloat(0f, 1f, 0f).apply {
            duration = 250
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                tapBrightness = anim.animatedValue as Float
                invalidate()
            }
            start()
        }
    }
    
    private fun findAppIndexAt(x: Float, y: Float): Int {
        val centerX = width / 2f + offsetX
        val centerY = height / 2f + offsetY
        val hex = calculator.pixelToHex(x, y, centerX, centerY)
        
        return hexPositions.indexOf(hex)
    }
}
