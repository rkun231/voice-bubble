package com.voicebubble.app

import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * 접근성 서비스. 하는 일은 하나뿐이다:
 * 받아쓰기가 끝났을 때 지금 커서가 있는 입력칸을 찾아 글을 넣는다.
 */
class InsertService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    /** 커서가 있는 입력칸에 글을 넣는다. 넣었으면 true, 넣을 칸이 없으면 false. */
    fun insert(text: String): Boolean {
        val node = findInputNode() ?: return false
        if (node.isPassword) return false

        val current = visibleText(node)
        val selStart = node.textSelectionStart
        val selEnd = node.textSelectionEnd
        // 이미 글이 있는 곳 바로 뒤에 넣을 때는 한 칸 띄운다
        val needSpace = selStart in 1..current.length && !current[selStart - 1].isWhitespace()
        val piece = if (needSpace) " $text" else text

        // 1) 붙여넣기: 커서 자리에 넣고, 원래 있던 글과 서식은 건드리지 않는다
        val clipboard = getSystemService(ClipboardManager::class.java)
        clipboard.setPrimaryClip(ClipData.newPlainText("받아쓰기", piece))
        if (node.performAction(AccessibilityNodeInfo.ACTION_PASTE)) return true

        // 2) 붙여넣기를 받지 않는 칸: 커서 자리에 끼워 넣은 전체 글로 바꾼다
        val start = if (selStart in 0..current.length) selStart else current.length
        val end = if (selEnd in start..current.length) selEnd else start
        val merged = current.substring(0, start) + piece + current.substring(end)
        val setText = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, merged)
        }
        if (!node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, setText)) return false
        val cursor = start + piece.length
        node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, Bundle().apply {
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, cursor)
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, cursor)
        })
        return true
    }

    /** 칸에 실제로 적혀 있는 글 (안내 문구가 보이는 빈칸이면 "") */
    private fun visibleText(node: AccessibilityNodeInfo): String {
        if (node.isShowingHintText) return ""
        val text = node.text?.toString() ?: return ""
        val hint = node.hintText?.toString()
        return if (hint != null && text == hint) "" else text
    }

    private fun findInputNode(): AccessibilityNodeInfo? {
        runCatching { findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }.getOrNull()
            ?.takeIf { it.isEditable }?.let { return it }
        runCatching { rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }.getOrNull()
            ?.takeIf { it.isEditable }?.let { return it }
        // 포커스 정보를 제대로 알려 주지 않는 앱이 있어 직접 찾아본다
        val roots = runCatching { windows.mapNotNull { it.root } }.getOrDefault(emptyList())
            .ifEmpty { listOfNotNull(rootInActiveWindow) }
        for (root in roots) {
            searchFocusedEditable(root, 0)?.let { return it }
        }
        return null
    }

    private fun searchFocusedEditable(node: AccessibilityNodeInfo, depth: Int): AccessibilityNodeInfo? {
        if (node.isEditable && node.isFocused) return node
        if (depth > 40) return null
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            searchFocusedEditable(child, depth + 1)?.let { return it }
        }
        return null
    }

    companion object {
        @Volatile
        var instance: InsertService? = null
            private set

        /** 설정에서 이 접근성 서비스가 켜져 있는지 */
        fun isEnabled(context: Context): Boolean {
            val enabled = Settings.Secure.getString(
                context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            val me = ComponentName(context, InsertService::class.java)
            return enabled.split(':').any { ComponentName.unflattenFromString(it) == me }
        }
    }
}
