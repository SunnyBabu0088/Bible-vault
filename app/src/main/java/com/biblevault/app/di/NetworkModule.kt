package com.biblevault.app.di

import com.biblevault.app.BuildConfig
import com.biblevault.app.core.network.ApiConfiguration
import com.biblevault.app.data.remote.AiApiService
import com.google.gson.Gson
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.concurrent.TimeUnit
import javax.inject.Named
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {

    @Provides
    @Singleton
    @Named("AiBaseUrl")
    fun provideAiBaseUrl(apiConfiguration: ApiConfiguration): String {
        return apiConfiguration.baseUrl
    }


    @Provides
    @Singleton
    fun provideOkHttpClient(
        @dagger.hilt.android.qualifiers.ApplicationContext context: android.content.Context
    ): OkHttpClient {
        val loggingInterceptor = HttpLoggingInterceptor().apply {
            level = if (BuildConfig.DEBUG) {
                HttpLoggingInterceptor.Level.BASIC
            } else {
                HttpLoggingInterceptor.Level.NONE
            }
            redactHeader("Authorization")
            redactHeader("X-Firebase-AppCheck")
        }

        val fetchFirebaseToken: (Boolean) -> String? = { forceRefresh ->
            try {
                if (com.google.firebase.FirebaseApp.getApps(context).isNotEmpty()) {
                    val user = com.google.firebase.auth.FirebaseAuth.getInstance().currentUser
                    if (user != null) {
                        val tokenTask = user.getIdToken(forceRefresh)
                        val tokenResult = com.google.android.gms.tasks.Tasks.await(tokenTask, 5, TimeUnit.SECONDS)
                        tokenResult?.token?.takeIf { it.isNotBlank() }
                    } else {
                        null
                    }
                } else {
                    null
                }
            } catch (_: Exception) {
                null
            }
        }

        val authInterceptor = okhttp3.Interceptor { chain ->
            val original = chain.request()
            val builder = original.newBuilder()
                .header("Accept", "application/json")

            if (original.header("x-request-id").isNullOrBlank()) {
                builder.header("x-request-id", "bv-" + java.util.UUID.randomUUID().toString().take(12))
            }

            // Safely propagate Firebase ID Token if authenticated (never trust client-supplied UIDs)
            val initialToken = fetchFirebaseToken(false)
            if (initialToken != null) {
                builder.header("Authorization", "Bearer $initialToken")
            }

            val response = chain.proceed(builder.build())

            // On HTTP 401 with an authenticated Firebase session, refresh the ID token once and retry
            if (response.code == 401 && initialToken != null && original.header("X-Auth-Retried") == null) {
                val refreshedToken = fetchFirebaseToken(true)
                if (!refreshedToken.isNullOrBlank() && refreshedToken != initialToken) {
                    response.close()
                    val retryRequest = original.newBuilder()
                        .header("Accept", "application/json")
                        .header("Authorization", "Bearer $refreshedToken")
                        .header("X-Auth-Retried", "1")
                        .build()
                    return@Interceptor chain.proceed(retryRequest)
                }
            }

            response
        }

        return OkHttpClient.Builder()
            .connectTimeout(90, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .addInterceptor(authInterceptor)
            .addInterceptor(loggingInterceptor)
            .build()
    }

    @Provides
    @Singleton
    fun provideRetrofit(
        okHttpClient: OkHttpClient,
        gson: Gson,
        @Named("AiBaseUrl") baseUrl: String
    ): Retrofit {
        return Retrofit.Builder()
            .baseUrl(baseUrl)
            .client(okHttpClient)
            .addConverterFactory(GsonConverterFactory.create(gson))
            .build()
    }

    @Provides
    @Singleton
    fun provideAiApiService(retrofit: Retrofit): AiApiService {
        return retrofit.create(AiApiService::class.java)
    }
}
