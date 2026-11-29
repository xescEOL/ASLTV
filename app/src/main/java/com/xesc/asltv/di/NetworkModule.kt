package com.xesc.asltv.di

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.xesc.asltv.data.remote.ApiService
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.inject.Singleton
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/**
 * Mòdul d'Hilt per configurar les dependències de xarxa (OkHttp, Retrofit, Gson).
 */
@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {

    /**
     * Proveeix un client OkHttp configurat per acceptar tots els certificats (necessari per a alguns servidors de llistes).
     */
    @Provides 
    @Singleton
    fun provideOkHttp(): OkHttpClient {
        val trustAllCerts = arrayOf<TrustManager>(object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
            override fun getAcceptedIssuers(): Array<X509Certificate> = arrayOf()
        })

        val sslContext = SSLContext.getInstance("SSL")
        sslContext.init(null, trustAllCerts, SecureRandom())

        return OkHttpClient.Builder()
            .sslSocketFactory(sslContext.socketFactory, trustAllCerts[0] as X509TrustManager)
            .hostnameVerifier { _, _ -> true }
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .addInterceptor(HttpLoggingInterceptor().apply {
                level = HttpLoggingInterceptor.Level.BASIC
            })
            .build()
    }

    /**
     * Proveeix la instància de Retrofit.
     */
    @Provides 
    @Singleton
    fun provideRetrofit(client: OkHttpClient): Retrofit = Retrofit.Builder()
        .baseUrl("https://placeholder.com/") // La URL es defineix dinàmicament en cada crida @Url
        .client(client)
        .build()

    /**
     * Proveeix el servei de l'API.
     */
    @Provides 
    @Singleton
    fun provideApiService(retrofit: Retrofit): ApiService =
        retrofit.create(ApiService::class.java)

    /**
     * Proveeix la instància de Gson per al parseig de JSON.
     */
    @Provides 
    @Singleton
    fun provideGson(): Gson = GsonBuilder().create()
}
