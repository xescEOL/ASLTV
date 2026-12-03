package com.xesc.asltv

import com.xesc.asltv.acestream.EngineControlPath
import com.xesc.asltv.acestream.EngineProxyAction
import com.xesc.asltv.acestream.EngineProxyReconciler
import org.junit.Assert.assertEquals
import org.junit.Test

class EngineProxyReconcilerTest {

    private val proxy = "socks5://user:pass@127.0.0.1:12345"
    private val oldProxy = "socks5://user:pass@127.0.0.1:12344"

    @Test
    fun directEngineWithWarpRunningAndNoStreamsRequestsRestart() {
        val decision = EngineProxyReconciler.decide(
            appliedProxy = null,
            desiredProxy = proxy,
            warpStarting = false,
            activeStreams = false
        )

        assertEquals(EngineProxyAction.RESTART, decision.action)
        assertEquals(EngineControlPath.WARP_PENDING, decision.controlPath)
    }

    @Test
    fun directEngineWithWarpRunningAndActiveStreamStaysPending() {
        val decision = EngineProxyReconciler.decide(
            appliedProxy = null,
            desiredProxy = proxy,
            warpStarting = false,
            activeStreams = true
        )

        assertEquals(EngineProxyAction.MARK_PENDING, decision.action)
        assertEquals(EngineControlPath.WARP_PENDING, decision.controlPath)
    }

    @Test
    fun unknownStreamStateNeverRestarts() {
        val decision = EngineProxyReconciler.decide(
            appliedProxy = null,
            desiredProxy = proxy,
            warpStarting = false,
            activeStreams = null
        )

        assertEquals(EngineProxyAction.MARK_PENDING, decision.action)
        assertEquals(EngineControlPath.WARP_PENDING, decision.controlPath)
    }

    @Test
    fun engineAlreadyUsingCurrentProxyDoesNothing() {
        val decision = EngineProxyReconciler.decide(
            appliedProxy = proxy,
            desiredProxy = proxy,
            warpStarting = false,
            activeStreams = false
        )

        assertEquals(EngineProxyAction.NONE, decision.action)
        assertEquals(EngineControlPath.WARP, decision.controlPath)
    }

    @Test
    fun engineDirectWithoutWarpDoesNothing() {
        val decision = EngineProxyReconciler.decide(
            appliedProxy = null,
            desiredProxy = null,
            warpStarting = false,
            activeStreams = false
        )

        assertEquals(EngineProxyAction.NONE, decision.action)
        assertEquals(EngineControlPath.DIRECT, decision.controlPath)
    }

    @Test
    fun warpRestartKeepsEngineOnOldProxyUntilWarpIsReady() {
        val decision = EngineProxyReconciler.decide(
            appliedProxy = oldProxy,
            desiredProxy = null,
            warpStarting = true,
            activeStreams = false
        )

        assertEquals(EngineProxyAction.WAIT, decision.action)
        assertEquals(EngineControlPath.WARP_PENDING, decision.controlPath)
    }

    @Test
    fun staleProxyWithWarpStoppedRestartsToDirectWhenIdle() {
        val decision = EngineProxyReconciler.decide(
            appliedProxy = oldProxy,
            desiredProxy = null,
            warpStarting = false,
            activeStreams = false
        )

        assertEquals(EngineProxyAction.RESTART, decision.action)
        assertEquals(EngineControlPath.DIRECT, decision.controlPath)
    }

    @Test
    fun staleProxyWithActiveStreamWaitsForPlaybackToEnd() {
        val decision = EngineProxyReconciler.decide(
            appliedProxy = oldProxy,
            desiredProxy = null,
            warpStarting = false,
            activeStreams = true
        )

        assertEquals(EngineProxyAction.MARK_PENDING, decision.action)
        assertEquals(EngineControlPath.DIRECT, decision.controlPath)
    }
}
