package com.xesc.asltv.desktop.util

import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.platform.win32.WinNT

/**
 * Pantalla completa nativa a Windows: treu la barra de títol i els marcs, cobreix
 * tot el monitor (inclosa la barra de tasques) i restaura la finestra en sortir.
 */
object WindowsWindow {
    private const val GWL_STYLE = -16
    private const val WS_CAPTION = 0x00C00000L
    private const val WS_THICKFRAME = 0x00040000L
    private const val SWP_SHOWWINDOW = 0x0040
    private const val SWP_FRAMECHANGED = 0x0020
    private const val MONITOR_DEFAULTTONEAREST = 2

    private interface User32Ext : Library {
        fun FindWindowW(lpClassName: WString?, lpWindowName: WString?): WinNT.HANDLE?
        fun GetWindowLongPtrW(hWnd: WinNT.HANDLE, nIndex: Int): Long
        fun SetWindowLongPtrW(hWnd: WinNT.HANDLE, nIndex: Int, dwNewLong: Long): Long
        fun SetWindowPos(
            hWnd: WinNT.HANDLE, hWndInsertAfter: Pointer?,
            x: Int, y: Int, cx: Int, cy: Int, uFlags: Int
        ): Boolean
        fun GetWindowRect(hWnd: WinNT.HANDLE, lpRect: Pointer): Boolean
        fun MonitorFromWindow(hWnd: WinNT.HANDLE, dwFlags: Int): WinNT.HANDLE?
        fun GetMonitorInfoW(hMonitor: WinNT.HANDLE, lpmi: Pointer): Boolean
    }

    private val user32: User32Ext? by lazy {
        runCatching {
            if (!System.getProperty("os.name").lowercase().contains("win")) null
            else Native.load("user32", User32Ext::class.java)
        }.getOrNull()
    }

    private var savedStyle: Long? = null
    private var savedRect: IntArray? = null

    private fun findWindow(title: String): WinNT.HANDLE? =
        runCatching { user32?.FindWindowW(null, WString(title)) }.getOrNull()

    private fun windowRect(u: User32Ext, hwnd: WinNT.HANDLE): IntArray? {
        val mem = Memory(16)
        if (!u.GetWindowRect(hwnd, mem)) return null
        return intArrayOf(mem.getInt(0), mem.getInt(4), mem.getInt(8), mem.getInt(12))
    }

    private fun monitorRect(u: User32Ext, hwnd: WinNT.HANDLE): IntArray? {
        val monitor = u.MonitorFromWindow(hwnd, MONITOR_DEFAULTTONEAREST) ?: return null
        val mem = Memory(40)
        mem.clear()
        mem.setInt(0, 40)
        if (!u.GetMonitorInfoW(monitor, mem)) return null
        // MONITORINFO: cbSize(0), rcMonitor left/top/right/bottom a partir de l'offset 4
        return intArrayOf(mem.getInt(4), mem.getInt(8), mem.getInt(12), mem.getInt(16))
    }

    @Synchronized
    fun enterFullscreen(title: String): Boolean {
        val u = user32 ?: return false
        if (savedStyle != null) return true
        val hwnd = findWindow(title) ?: return false
        return runCatching {
            val style = u.GetWindowLongPtrW(hwnd, GWL_STYLE)
            val rect = windowRect(u, hwnd) ?: return false
            val monitor = monitorRect(u, hwnd) ?: rect
            savedStyle = style
            savedRect = rect
            val newStyle = style and (WS_CAPTION or WS_THICKFRAME).inv()
            u.SetWindowLongPtrW(hwnd, GWL_STYLE, newStyle)
            u.SetWindowPos(
                hwnd, Pointer(-1L), // HWND_TOPMOST
                monitor[0], monitor[1], monitor[2] - monitor[0], monitor[3] - monitor[1],
                SWP_FRAMECHANGED or SWP_SHOWWINDOW
            )
            true
        }.getOrDefault(false)
    }

    @Synchronized
    fun exitFullscreen(title: String): Boolean {
        val u = user32 ?: return false
        val originalStyle = savedStyle ?: return false
        val rect = savedRect
        savedStyle = null
        savedRect = null
        val hwnd = findWindow(title) ?: return false
        return runCatching {
            u.SetWindowLongPtrW(hwnd, GWL_STYLE, originalStyle)
            val (x, y, w, h) = if (rect != null) {
                listOf(rect[0], rect[1], rect[2] - rect[0], rect[3] - rect[1])
            } else listOf(100, 100, 1200, 700)
            u.SetWindowPos(
                hwnd, Pointer(-2L), // HWND_NOTOPMOST
                x, y, w, h, SWP_FRAMECHANGED or SWP_SHOWWINDOW
            )
            true
        }.getOrDefault(false)
    }
}
