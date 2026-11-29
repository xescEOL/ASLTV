package com.xesc.asltv.data.remote

import okhttp3.ResponseBody
import retrofit2.http.GET
import retrofit2.http.Streaming
import retrofit2.http.Url

/**
 * Interfície de Retrofit per a les crides a l'API externa.
 * S'utilitzen URLs dinàmiques per descarregar les llistes i la guia de canals.
 */
interface ApiService {
    
    /**
     * Descarrega el contingut d'una llista de canals des d'una URL específica.
     */
    @GET
    suspend fun fetchList(@Url url: String): ResponseBody

    /**
     * Descarrega el fitxer XMLTV de la guia de programació (EPG).
     * S'utilitza @Streaming per processar fitxers grans sense carregar-los completament en memòria.
     */
    @Streaming
    @GET
    suspend fun fetchEpg(@Url url: String): ResponseBody
}
