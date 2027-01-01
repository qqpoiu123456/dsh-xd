package io.github.jackwener.dsh.core.data

import android.app.Application
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** Old users' `engine_keep_alive=true` must become Always (never silently turn off their bots). */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class KeepAliveMigrationTest {
    @Rule @JvmField val tmp = TemporaryFolder()

    private suspend fun <T> withStore(file: File, block: suspend (SettingsRepository) -> T): T {
        val job = SupervisorJob()
        val scope = CoroutineScope(job + Dispatchers.IO)
        return try { block(SettingsRepository(SettingsRepository.createStore(scope) { file })) }
        finally { job.cancelAndJoin() }
    }

    @Test fun `legacy boolean true migrates to Always and false stays Off`() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        val legacyKey = booleanPreferencesKey("engine_keep_alive")

        for ((old, expected) in listOf(true to KeepAliveMode.Always, false to KeepAliveMode.Off)) {
            val file = File(tmp.root, "migrate-$old.preferences_pb")
            val job = SupervisorJob()
            val scope = CoroutineScope(job + Dispatchers.IO)
            try {
                val ds = SettingsRepository.createStore(scope) { file }
                ds.edit { it[legacyKey] = old }
            } finally { job.cancelAndJoin() }

            withStore(file) { repo ->
                val s = repo.current()
                assertEquals(expected, s.engineKeepAliveMode)
                assertEquals(expected != KeepAliveMode.Off, s.engineKeepAlive)
                // Writing the new enum removes the legacy key cleanly.
                repo.setEngineKeepAliveMode(KeepAliveMode.Smart)
            }
            withStore(file) { repo ->
                assertEquals(KeepAliveMode.Smart, repo.current().engineKeepAliveMode)
            }
        }
    }

    @Test fun `fresh settings default to Off and auto memory tier`() = runBlocking {
        val file = tmp.newFile("fresh.preferences_pb").apply { delete() }
        withStore(file) { repo ->
            val s = repo.current()
            assertEquals(KeepAliveMode.Off, s.engineKeepAliveMode)
            assertEquals(false, s.engineKeepAlive)
            assertNull(s.engineMemoryMb)
            repo.setEngineMemoryMb(384)
            assertEquals(384, repo.current().engineMemoryMb)
            repo.setEngineMemoryMb(null)
            assertNull(repo.current().engineMemoryMb)
        }
    }
}
