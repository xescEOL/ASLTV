package com.xesc.asltv.desktop.process

import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.WinNT
import com.sun.jna.WString
import com.xesc.asltv.desktop.util.Log

/**
 * Job Object de Windows amb KILL_ON_JOB_CLOSE: tots els processos fills
 * (outpace.exe, wireproxy.exe) es tan quan l'aplicació acaba, fins i tot si pateix.
 */
object WindowsJob {
    private const val JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE = 0x00002000
    private const val JobObjectExtendedLimitInformation = 9
    private const val PROCESS_SET_QUOTA = 0x0100
    private const val PROCESS_TERMINATE = 0x0001

    interface Kernel32Ext : Library {
        fun CreateJobObjectW(lpJobAttributes: Pointer?, lpName: WString?): WinNT.HANDLE?
        fun SetInformationJobObject(hJob: WinNT.HANDLE, infoClass: Int, lpInfo: Pointer, cbInfo: Int): Boolean
        fun OpenProcess(dwDesiredAccess: Int, bInheritHandle: Boolean, dwProcessId: Int): WinNT.HANDLE?
        fun AssignProcessToJobObject(hJob: WinNT.HANDLE, hProcess: WinNT.HANDLE): Boolean
        fun CloseHandle(hObject: WinNT.HANDLE): Boolean
    }

    private val kernel32: Kernel32Ext? by lazy {
        try {
            if (!System.getProperty("os.name").lowercase().contains("win")) null
            else Native.load("kernel32", Kernel32Ext::class.java)
        } catch (e: Throwable) {
            Log.w("WindowsJob", "No s'ha pogut carregar kernel32: ${e.message}")
            null
        }
    }

    private val jobHandle: WinNT.HANDLE? by lazy {
        val k = kernel32 ?: return@lazy null
        try {
            val job = k.CreateJobObjectW(null, null) ?: return@lazy null
            // JOBOBJECT_EXTENDED_LIMIT_INFORMATION: LimitFlags és a l'offset 16 (x64 i x86 amb alineació).
            val size = if (com.sun.jna.Platform.is64Bit()) 144 else 112
            val mem = Memory(size.toLong())
            mem.clear()
            mem.setInt(16L, JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE)
            val ok = k.SetInformationJobObject(job, JobObjectExtendedLimitInformation, mem, size)
            if (!ok) {
                Log.w("WindowsJob", "SetInformationJobObject ha fallat: ${Native.getLastError()}")
                k.CloseHandle(job)
                null
            } else job
        } catch (e: Throwable) {
            Log.w("WindowsJob", "No s'ha pogut crear el Job Object: ${e.message}")
            null
        }
    }

    /** Assigna un procés acabat de crear al Job Object (best-effort). */
    fun assign(process: Process) {
        val k = kernel32 ?: return
        val job = jobHandle ?: return
        try {
            val pid = process.pid().toInt()
            val hProcess = k.OpenProcess(PROCESS_SET_QUOTA or PROCESS_TERMINATE, false, pid) ?: return
            try {
                if (!k.AssignProcessToJobObject(job, hProcess)) {
                    Log.w("WindowsJob", "AssignProcessToJobObject ha fallat (pid=$pid, error=${Native.getLastError()})")
                }
            } finally {
                k.CloseHandle(hProcess)
            }
        } catch (e: Throwable) {
            Log.w("WindowsJob", "No s'ha pogut assignar el procés al Job Object: ${e.message}")
        }
    }
}

/** Llança processos fills de Windows amb sortida capturada i sense finestra de consola. */
object ProcessLauncher {
    fun start(
        command: List<String>,
        workingDir: java.io.File?,
        environment: Map<String, String> = emptyMap(),
        onLine: (String) -> Unit,
        onExit: (Int) -> Unit
    ): Process {
        val pb = ProcessBuilder(command)
            .redirectErrorStream(true)
            .apply {
                if (workingDir != null) directory(workingDir)
                environment().putAll(environment)
            }
        val process = pb.start()
        runCatching { process.outputStream.close() }
        WindowsJob.assign(process)

        Thread({
            try {
                process.inputStream.bufferedReader(Charsets.UTF_8).forEachLine { line ->
                    runCatching { onLine(line) }
                }
            } catch (_: Exception) {
                // El flux es tanca quan el procés acaba.
            }
        }, "asltv-proc-log-${command.firstOrNull()?.let { java.io.File(it).name } ?: "proc"}").apply {
            isDaemon = true
        }.start()

        Thread({
            val code = runCatching { process.waitFor() }.getOrDefault(-1)
            runCatching { onExit(code) }
        }, "asltv-proc-wait").apply {
            isDaemon = true
        }.start()

        return process
    }
}
