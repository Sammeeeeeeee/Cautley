package app.cautley

import android.content.ContentResolver
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

/** "Set as" in a gallery: its photo becomes the wallpaper, as if it had been picked here. */
class Given : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The photo may only be read for as long as this is open. Until it has been, the gallery stays in view.
        lifecycleScope.launch {
            if (hang()) startActivity(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).setClass(this@Given, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            else Toast.makeText(this@Given, "This photo can’t be opened", Toast.LENGTH_SHORT).show()
            finish()
        }
    }

    /** Whichever wallpaper is up now makes way. */
    private suspend fun hang(): Boolean {
        // Anything else could be a file of our own.
        val photo = intent.data?.takeIf { it.scheme == ContentResolver.SCHEME_CONTENT } ?: return false
        val (wide, tall) = screen()
        return cautley.pictures.run { choose(photo, nights && resources.configuration.dark, wide, tall) }.also {
            if (it) cautley.choices.run {
                settle(false)
                hides = .5f
            }
        }
    }
}
