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
                HttpLoggingInterceptor.Level.BODY
            } else {
                HttpLoggingInterceptor.Level.NONE
            }
        }

        val authInterceptor = okhttp3.Interceptor { chain ->
            val original = chain.request()
            val builder = original.newBuilder()
                .header("Accept", "application/json")

            if (original.header("x-request-id").isNullOrBlank()) {
                builder.header("x-request-id", "bv-" + java.util.UUID.randomUUID().toString().take(12))
            }

            // Safely propagate Firebase ID Token if authenticated
            try {
                if (com.google.firebase.FirebaseApp.getApps(context).isNotEmpty()) {
                    val user = com.google.firebase.auth.FirebaseAuth.getInstance().currentUser
                    if (user != null) {
                        val tokenTask = user.getIdToken(false)
                        val tokenResult = com.google.android.gms.tasks.Tasks.await(tokenTask, 3, TimeUnit.SECONDS)
                        val token = tokenResult?.token
                        if (!token.isNullOrBlank()) {
                            builder.header("Authorization", "Bearer $token")
                        }
                    }
                }
            } catch (_: Exception) {
                // Safe: Firebase uninitialized or anonymous session
            }

            chain.proceed(builder.build())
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
