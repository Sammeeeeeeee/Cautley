package app.cautley

import android.content.Context
import android.os.PowerManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Whether the phone saves its battery. Then nothing moves for long that nobody has touched, and what does costs less. */
object Thrift {
    var on by mutableStateOf(false)
        private set

    fun look(context: Context) {
        on = context.getSystemService(PowerManager::class.java).isPowerSaveMode
    }
}
