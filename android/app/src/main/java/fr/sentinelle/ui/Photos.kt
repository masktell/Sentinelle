package fr.sentinelle.ui

import coil3.ImageLoader
import coil3.PlatformContext
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import okhttp3.OkHttpClient

/** Wikimedia refuse une application qui ne dit pas son nom. */
private const val AGENT = "Mozilla/5.0 (compatible; Sentinelle/1.0)"

fun clientPhotos(): OkHttpClient = OkHttpClient.Builder()
    .addInterceptor { chaine -> chaine.proceed(chaine.request().newBuilder().header("User-Agent", AGENT).build()) }
    .build()

fun chargeurPhotos(contexte: PlatformContext): ImageLoader =
    ImageLoader.Builder(contexte).components { add(OkHttpNetworkFetcherFactory(callFactory = { clientPhotos() })) }.build()
