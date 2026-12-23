package com.tfthelper.service

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.view.ViewGroup

/**
 * v3.6: 칩을 왼쪽부터 가로로 채우다가 폭이 모자라면 **다음 줄로 줄바꿈**하는 레이아웃.
 *
 * 왜 필요한가 (실기기 65416)
 *  - 펼친 패널의 칩 줄(`chipScroll`)이 가로 스크롤(HorizontalScrollView)이라, 칩이 많으면
 *    오른쪽 끝 `⚠ unknown 5` 같은 칩이 패널 밖으로 잘려 반쪽만 보였다(스크롤바도 없어 알아채기 어렵다).
 *  - 줄바꿈 레이아웃으로 바꿔 칩이 항상 패널 안에 전부 보이게 한다.
 *
 * 측정 시 자식 View 는 AT_MOST(parentWidth) 로 측정하고, 각 자식의 오른쪽 여백(marginEnd/rightMargin)과
 * 줄 간격을 반영해 줄을 나눈다. 높이는 줄 수에 맞춰 wrap_content 로 보고한다.
 */
class FlowChipLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : ViewGroup(context, attrs) {

    private val density = resources.displayMetrics.density
    private val hGapPx = (4f * density).toInt()
    private val vGapPx = (3f * density).toInt()

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val widthMode = MeasureSpec.getMode(widthMeasureSpec)
        val widthSize = MeasureSpec.getSize(widthMeasureSpec)
        val maxWidth = if (widthMode == MeasureSpec.UNSPECIFIED) Int.MAX_VALUE else widthSize
        val padL = paddingLeft
        val padR = paddingRight
        val padT = paddingTop
        val padB = paddingBottom
        val avail = (maxWidth - padL - padR).coerceAtLeast(0)

        val childWidthSpec = MeasureSpec.makeMeasureSpec(avail, MeasureSpec.AT_MOST)
        val childHeightSpec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)

        var x = 0
        var y = 0
        var rowHeight = 0
        var widest = 0
        var visibleChildren = 0
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child.visibility == GONE) continue
            child.measure(childWidthSpec, childHeightSpec)
            val cw = child.measuredWidth.coerceAtMost(avail)
            val ch = child.measuredHeight
            val lp = child.layoutParams as? MarginLayoutParams
            val leftMargin = lp?.leftMargin ?: 0
            val rightMargin = lp?.rightMargin ?: 0
            val need = leftMargin + cw + rightMargin
            if (x > 0 && x + need > avail) {
                x = 0
                y += rowHeight + vGapPx
                rowHeight = 0
            }
            x += need + hGapPx
            if (x - hGapPx > widest) widest = x - hGapPx
            if (ch > rowHeight) rowHeight = ch
            visibleChildren++
        }
        val contentHeight = if (visibleChildren == 0) 0 else y + rowHeight
        val measuredW = when (widthMode) {
            MeasureSpec.UNSPECIFIED -> widest + padL + padR
            else -> widthSize
        }
        val measuredH = contentHeight + padT + padB
        setMeasuredDimension(measuredW, measuredH)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val avail = (width - paddingLeft - paddingRight).coerceAtLeast(0)
        var x = 0
        var y = 0
        var rowHeight = 0
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child.visibility == GONE) continue
            val cw = child.measuredWidth.coerceAtMost(avail)
            val ch = child.measuredHeight
            val lp = child.layoutParams as? MarginLayoutParams
            val leftMargin = lp?.leftMargin ?: 0
            val rightMargin = lp?.rightMargin ?: 0
            val need = leftMargin + cw + rightMargin
            if (x > 0 && x + need > avail) {
                x = 0
                y += rowHeight + vGapPx
                rowHeight = 0
            }
            val childLeft = paddingLeft + x + leftMargin
            child.layout(childLeft, paddingTop + y, childLeft + cw, paddingTop + y + ch)
            x += need + hGapPx
            if (ch > rowHeight) rowHeight = ch
        }
    }
}
