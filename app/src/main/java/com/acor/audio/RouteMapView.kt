package com.acor.audio

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Peta ringan: kotak polos berisi nama dan data, garis lurus tipis hanya untuk jalur yang pasti.
 * Tanpa animasi; digambar ulang hanya saat data, ukuran, atau pilihan berubah.
 * Garis transparan boleh bersilangan. Sambungan HANYA di titik bulat penuh di ujung garis;
 * garis yang bersilangan tanpa titik tidak tersambung.
 */
class RouteMapView(context: Context) : View(context) {
    private class NodeGeo(val rect: RectF, val title: StaticLayout, val detail: StaticLayout)
    private class EdgeGeo(val x1: Float, val y1: Float, val x2: Float, val y2: Float)

    private var nodes: List<MapNode> = emptyList()
    private var edges: List<MapEdge> = emptyList()
    private val nodeGeo = HashMap<String, NodeGeo>()
    private val edgeGeo = HashMap<String, EdgeGeo>()
    private var geoValid = false
    private var selectedEdge: String? = null

    var onNodeTap: ((MapNode) -> Unit)? = null
    var onEdgeTap: ((MapEdge) -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val slop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private var downX = 0f
    private var downY = 0f
    private var downTime = 0L

    private val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = Color.rgb(27, 34, 46) }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = dp(1.5f) }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = sp(11f); typeface = Typeface.DEFAULT_BOLD
    }
    private val detailPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(170, 184, 202); textSize = sp(9f)
    }
    private val markPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = Color.rgb(255, 214, 90) }

    private fun dp(v: Float): Float = v * density
    private fun sp(v: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)

    fun setModel(newNodes: List<MapNode>, newEdges: List<MapEdge>) {
        val sameSize = nodes.size == newNodes.size
        nodes = newNodes
        edges = newEdges
        if (selectedEdge != null && edges.none { it.key == selectedEdge }) selectedEdge = null
        geoValid = false
        if (!sameSize) requestLayout()
        invalidate()
    }

    fun selectEdge(key: String?) {
        selectedEdge = key
        invalidate()
    }

    private fun columnCount(role: NodeRole) = nodes.count { it.role == role }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val rows = max(1, max(columnCount(NodeRole.SOURCE), max(columnCount(NodeRole.WORK), columnCount(NodeRole.SINK))))
        val h = max(dp(150f), rows * (BOX_H + GAP) * density + dp(8f)).toInt()
        setMeasuredDimension(w, h)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        geoValid = false
    }

    private fun layoutOf(text: String, paint: TextPaint, width: Int, lines: Int): StaticLayout {
        val safe = if (text.isEmpty()) " " else text
        return StaticLayout.Builder.obtain(safe, 0, safe.length, paint, max(width, 40))
            .setMaxLines(lines)
            .setEllipsize(TextUtils.TruncateAt.END)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .build()
    }

    private fun placeColumn(list: List<MapNode>, left: Float, boxW: Float) {
        val boxH = dp(BOX_H)
        val textW = (boxW - dp(16f)).toInt()
        list.forEachIndexed { i, n ->
            val top = dp(4f) + i * (boxH + dp(GAP))
            val rect = RectF(left, top, left + boxW, top + boxH)
            nodeGeo[n.key] = NodeGeo(rect, layoutOf(n.title, titlePaint, textW, 2), layoutOf(n.detail, detailPaint, textW, 2))
        }
    }

    private fun computeGeometry() {
        nodeGeo.clear()
        edgeGeo.clear()
        val w = width.toFloat()
        val pad = dp(4f)
        val src = nodes.filter { it.role == NodeRole.SOURCE }
        val work = nodes.filter { it.role == NodeRole.WORK }
        val snk = nodes.filter { it.role == NodeRole.SINK }
        val cols = if (work.isEmpty()) 2 else 3
        val gapX = if (work.isEmpty()) w * 0.18f else w * 0.07f
        val boxW = (w - 2 * pad - (cols - 1) * gapX) / cols
        placeColumn(src, pad, boxW)
        if (work.isNotEmpty()) placeColumn(work, pad + boxW + gapX, boxW)
        placeColumn(snk, w - pad - boxW, boxW)

        // titik sambung tiap garis disebar di sisi kotak supaya tidak menumpuk
        val outCount = HashMap<String, Int>()
        val inCount = HashMap<String, Int>()
        for (e in edges) {
            outCount[e.fromKey] = (outCount[e.fromKey] ?: 0) + 1
            inCount[e.toKey] = (inCount[e.toKey] ?: 0) + 1
        }
        val outIdx = HashMap<String, Int>()
        val inIdx = HashMap<String, Int>()
        for (e in edges) {
            val a = nodeGeo[e.fromKey]?.rect ?: continue
            val b = nodeGeo[e.toKey]?.rect ?: continue
            val oi = outIdx.getOrDefault(e.fromKey, 0)
            val ii = inIdx.getOrDefault(e.toKey, 0)
            outIdx[e.fromKey] = oi + 1
            inIdx[e.toKey] = ii + 1
            val y1 = a.top + a.height() * (oi + 1) / (outCount.getValue(e.fromKey) + 1)
            val y2 = b.top + b.height() * (ii + 1) / (inCount.getValue(e.toKey) + 1)
            edgeGeo[e.key] = EdgeGeo(a.right, y1, b.left, y2)
        }
        geoValid = true
    }

    private fun colorFor(state: Int): Int = when (state) {
        1 -> Color.rgb(70, 215, 130)
        2 -> Color.rgb(255, 160, 60)
        else -> Color.rgb(130, 145, 165)
    }

    override fun onDraw(canvas: Canvas) {
        if (!geoValid) computeGeometry()
        // garis dulu (di bawah kotak), transparan ~35%
        for (e in edges) {
            val g = edgeGeo[e.key] ?: continue
            val sel = e.key == selectedEdge
            val c = colorFor(e.state)
            linePaint.color = if (sel) c else Color.argb(90, Color.red(c), Color.green(c), Color.blue(c))
            linePaint.strokeWidth = if (sel) dp(4.5f) else dp(1.5f)
            canvas.drawLine(g.x1, g.y1, g.x2, g.y2, linePaint)
            dotPaint.color = c
            val r = if (sel) dp(5f) else dp(3.5f)
            canvas.drawCircle(g.x1, g.y1, r, dotPaint)
            canvas.drawCircle(g.x2, g.y2, r, dotPaint)
        }
        for (n in nodes) drawNode(canvas, n)
    }

    private fun drawNode(canvas: Canvas, n: MapNode) {
        val g = nodeGeo[n.key] ?: return
        canvas.drawRect(g.rect, boxPaint)
        borderPaint.color = colorFor(n.state)
        canvas.drawRect(g.rect, borderPaint)
        canvas.save()
        canvas.translate(g.rect.left + dp(8f), g.rect.top + dp(5f))
        g.title.draw(canvas)
        canvas.translate(0f, g.title.height.toFloat() + dp(2f))
        g.detail.draw(canvas)
        canvas.restore()
        if (n.hasAlias || n.note.isNotBlank()) canvas.drawCircle(g.rect.right - dp(7f), g.rect.top + dp(7f), dp(3f), markPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x; downY = event.y; downTime = event.eventTime
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (hypot(event.x - downX, event.y - downY) <= slop && event.eventTime - downTime < 600L) handleTap(event.x, event.y)
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun distToSegment(px: Float, py: Float, g: EdgeGeo): Float {
        val dx = g.x2 - g.x1
        val dy = g.y2 - g.y1
        val len2 = dx * dx + dy * dy
        val t = if (len2 == 0f) 0f else min(1f, max(0f, ((px - g.x1) * dx + (py - g.y1) * dy) / len2))
        return hypot(px - (g.x1 + t * dx), py - (g.y1 + t * dy))
    }

    private fun handleTap(x: Float, y: Float) {
        if (!geoValid) computeGeometry()
        for (n in nodes) {
            val g = nodeGeo[n.key] ?: continue
            if (g.rect.contains(x, y)) { onNodeTap?.invoke(n); return }
        }
        var best: MapEdge? = null
        var bestD = dp(16f)
        for (e in edges) {
            val g = edgeGeo[e.key] ?: continue
            val d = distToSegment(x, y, g)
            if (d < bestD) { bestD = d; best = e }
        }
        best?.let { selectedEdge = it.key; invalidate(); onEdgeTap?.invoke(it) }
    }

    companion object {
        private const val BOX_H = 62f
        private const val GAP = 10f
    }
}
