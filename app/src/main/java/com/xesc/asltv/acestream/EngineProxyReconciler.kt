package com.xesc.asltv.acestream

internal enum class EngineProxyAction {
    NONE,
    WAIT,
    MARK_PENDING,
    RESTART
}

internal data class EngineProxyDecision(
    val action: EngineProxyAction,
    val controlPath: EngineControlPath?,
    val detail: String
)

/**
 * Decideix si cal reiniciar el motor intern perquè agafi (o deixi) el proxy
 * de control de WARP.
 *
 * El reinici només es fa quan el motor és en repòs. Si hi ha un canal actiu,
 * o no es pot comprovar, es marca com a pendent i no es toca la reproducció.
 */
internal object EngineProxyReconciler {

    fun decide(
        appliedProxy: String?,
        desiredProxy: String?,
        warpStarting: Boolean,
        activeStreams: Boolean?
    ): EngineProxyDecision {
        // Durant un reinici de WARP no canviem el motor a directe: esperem
        // que WARP torni a estar operatiu i després apliquem el proxy nou.
        if (warpStarting && appliedProxy != desiredProxy) {
            return EngineProxyDecision(
                action = EngineProxyAction.WAIT,
                controlPath = if (appliedProxy != null) {
                    EngineControlPath.WARP_PENDING
                } else {
                    EngineControlPath.DIRECT
                },
                detail = "WARP s'està reiniciant; el motor esperarà que torni a estar operatiu."
            )
        }

        if (appliedProxy == desiredProxy) {
            return EngineProxyDecision(
                action = EngineProxyAction.NONE,
                controlPath = if (appliedProxy != null) {
                    EngineControlPath.WARP
                } else {
                    EngineControlPath.DIRECT
                },
                detail = if (appliedProxy != null) {
                    "El catàleg i les APIs surten pel túnel selectiu; el vídeo i els peers van directes."
                } else {
                    "El motor no té cap proxy WARP actiu; el catàleg sortirà directe."
                }
            )
        }

        if (activeStreams == null || activeStreams) {
            val desiredWarp = desiredProxy != null
            return EngineProxyDecision(
                action = EngineProxyAction.MARK_PENDING,
                controlPath = if (desiredWarp) {
                    EngineControlPath.WARP_PENDING
                } else {
                    EngineControlPath.DIRECT
                },
                detail = when {
                    activeStreams == true && desiredWarp ->
                        "WARP ja funciona; el motor es reiniciarà quan acabi el canal actual."
                    activeStreams == true ->
                        "WARP no està actiu; el motor continua directe fins que acabi el canal actual."
                    desiredWarp ->
                        "No s'ha pogut comprovar si hi ha un canal actiu; no es reinicia per seguretat."
                    else ->
                        "No s'ha pogut comprovar si hi ha un canal actiu; el proxy anterior es netejarà més tard."
                }
            )
        }

        return EngineProxyDecision(
            action = EngineProxyAction.RESTART,
            controlPath = if (desiredProxy != null) {
                EngineControlPath.WARP_PENDING
            } else {
                EngineControlPath.DIRECT
            },
            detail = if (desiredProxy != null) {
                "Reiniciant el motor per aplicar el túnel WARP..."
            } else {
                "Reiniciant el motor per tornar a connexió directa..."
            }
        )
    }
}
