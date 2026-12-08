package com.lanpinggai.lan2fa.di

import android.content.Context
import com.lanpinggai.lan2fa.BuildConfig
import com.lanpinggai.lan2fa.core.crypto.KeystoreCrypto
import com.lanpinggai.lan2fa.data.qr.QrImageDecoder
import com.lanpinggai.lan2fa.data.storage.IconRepository
import com.lanpinggai.lan2fa.data.storage.VaultStorage
import com.lanpinggai.lan2fa.data.sync.SyncApiClient
import com.lanpinggai.lan2fa.data.update.UpdateRepository
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.serialization.json.Json
import okhttp3.ConnectionSpec
import okhttp3.OkHttpClient
import okhttp3.TlsVersion
import java.util.concurrent.TimeUnit
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AppModule {

    @Provides
    @Singleton
    fun provideJson(): Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
        isLenient = true
    }

    @Provides
    @Singleton
    fun provideOkHttpClient(): OkHttpClient {
        val tlsSpec = ConnectionSpec.Builder(ConnectionSpec.MODERN_TLS)
            .tlsVersions(TlsVersion.TLS_1_3, TlsVersion.TLS_1_2)
            .build()

        val specs = if (BuildConfig.DEBUG) {
            // Release strictly forbids cleartext; Debug allows CLEARTEXT only alongside
            // network_security_config.xml + SyncApiClient localhost/10.0.2.2 host check.
            listOf(tlsSpec, ConnectionSpec.CLEARTEXT)
        } else {
            listOf(tlsSpec)
        }

        return OkHttpClient.Builder()
            .connectionSpecs(specs)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    @Provides
    @Singleton
    fun provideKeystoreCrypto(): KeystoreCrypto = KeystoreCrypto()

    @Provides
    @Singleton
    fun provideVaultStorage(
        @ApplicationContext context: Context,
        keystoreCrypto: KeystoreCrypto,
        json: Json
    ): VaultStorage = VaultStorage(context, keystoreCrypto, json)

    @Provides
    @Singleton
    fun provideIconRepository(
        @ApplicationContext context: Context,
        okHttpClient: OkHttpClient
    ): IconRepository = IconRepository(context, okHttpClient)

    @Provides
    @Singleton
    fun provideSyncApiClient(
        okHttpClient: OkHttpClient,
        json: Json
    ): SyncApiClient = SyncApiClient(okHttpClient, json, allowDebugLocalhostHttp = BuildConfig.DEBUG)

    @Provides
    @Singleton
    fun provideQrImageDecoder(
        @ApplicationContext context: Context
    ): QrImageDecoder = QrImageDecoder(context)

    @Provides
    @Singleton
    fun provideUpdateRepository(
        @ApplicationContext context: Context,
        okHttpClient: OkHttpClient,
        json: Json
    ): UpdateRepository = UpdateRepository(context, okHttpClient, json)
}
