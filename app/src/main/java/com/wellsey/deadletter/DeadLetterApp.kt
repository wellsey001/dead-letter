package com.wellsey.deadletter

import androidx.compose.foundation.layout.fillMaxSize
import android.app.Application
import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.wellsey.deadletter.mail.LoginRefused
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

class DeadLetterApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Store.init(this)
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        Opening.play(this, savedInstanceState, R.raw.opening, 0xFFFF8C7A.toInt())
        setContent {
        androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize()) { DeadLetterTheme {
com.wellsey.deadletter.SeasonalTheme { DeadLetterUi() }
} 
            com.wellsey.deadletter.SeasonalLayer()
        }
    }
    }
}

/** Bins new mail from blocked senders in the background. */
class SweepWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        try {
            Store.sweep()
            Result.success()
        } catch (e: LoginRefused) {
            Result.success() // asking again won't help until they sign in again
        } catch (e: IOException) {
            Result.retry()
        }
    }
}
