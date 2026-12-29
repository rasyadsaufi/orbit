package com.squid.orbit.feature.backup.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What the Data Backup screen says it is doing.
 *
 * Four states, and the one that carries real weight is the fourth: a backup
 * that worked three weeks ago and has failed every night since must not read as
 * "backed up 3 weeks ago". That phrasing is technically true and practically a
 * lie, and silent decay is the exact way backup features betray people.
 */
class BackupStateTest {

    private val now = 1_758_800_000_000L
    private val day = 86_400_000L

    @Test
    fun `no account is no destination`() {
        val state = backupStateFor(
            connected = false,
            lastBackupAt = null,
            lastFailureAt = null,
            lastFailureMessage = null,
        )
        assertEquals(BackupHealth.NOT_CONNECTED, state.health)
        assertTrue(state.needsAttention)
    }

    @Test
    fun `signed out beats everything else we might have said`() {
        // Even with a successful backup recorded from before signing out.
        val state = backupStateFor(
            connected = false,
            lastBackupAt = now - day,
            lastFailureAt = null,
            lastFailureMessage = null,
        )
        assertEquals(BackupHealth.NOT_CONNECTED, state.health)
    }

    @Test
    fun `connected with nothing taken yet`() {
        val state = backupStateFor(
            connected = true,
            lastBackupAt = null,
            lastFailureAt = null,
            lastFailureMessage = null,
        )
        assertEquals(BackupHealth.NEVER_BACKED_UP, state.health)
    }

    @Test
    fun `a successful backup is the good case`() {
        val state = backupStateFor(
            connected = true,
            lastBackupAt = now - 2 * day,
            lastFailureAt = null,
            lastFailureMessage = null,
            backupCount = 4,
        )
        assertEquals(BackupHealth.BACKED_UP, state.health)
        assertFalse(state.needsAttention)
        assertEquals(4, state.backupCount)
    }

    @Test
    fun `a failure since the last success wins the headline`() {
        // The case this whole type exists for.
        val state = backupStateFor(
            connected = true,
            lastBackupAt = now - 21 * day,
            lastFailureAt = now - day,
            lastFailureMessage = "There is no room left in that Google Drive",
        )
        assertEquals(BackupHealth.LAST_ATTEMPT_FAILED, state.health)
        assertTrue(state.needsAttention)
        assertEquals("There is no room left in that Google Drive", state.lastFailureMessage)
        // The old success is still carried, for the screen to mention if it wants.
        assertEquals(now - 21 * day, state.lastBackupAt)
    }

    @Test
    fun `an old failure that a later backup put right is not shown`() {
        val state = backupStateFor(
            connected = true,
            lastBackupAt = now - day,
            lastFailureAt = now - 5 * day,
            lastFailureMessage = "Drive was unreachable",
        )
        assertEquals(BackupHealth.BACKED_UP, state.health)
        assertNull(state.lastFailureAt)
        assertNull(state.lastFailureMessage)
    }

    @Test
    fun `a failure at the same moment as a success counts as current`() {
        // They cannot really be simultaneous, but a clock with one-second
        // resolution can make them look it, and the safe reading of a tie is
        // the one that does not hide a problem.
        val state = backupStateFor(
            connected = true,
            lastBackupAt = now,
            lastFailureAt = now,
            lastFailureMessage = "something went wrong",
        )
        assertEquals(BackupHealth.LAST_ATTEMPT_FAILED, state.health)
    }

    @Test
    fun `a first attempt that failed is a failure, not a fresh start`() {
        val state = backupStateFor(
            connected = true,
            lastBackupAt = null,
            lastFailureAt = now - 60_000L,
            lastFailureMessage = "Sign in with Google again",
        )
        assertEquals(BackupHealth.LAST_ATTEMPT_FAILED, state.health)
    }

    // -------------------------------------------------- a revoked Drive grant

    @Test
    fun `a revoked grant is its own state, not another failure`() {
        // Different action: nothing is broken and nothing is lost, the person
        // just has to say yes again. Burying that next to a full disk sends
        // them looking for a problem that is not there.
        val state = backupStateFor(
            connected = true,
            lastBackupAt = now - 2 * day,
            lastFailureAt = now - day,
            lastFailureMessage = "Google would not renew access to Drive",
            reauthRequired = true,
        )
        assertEquals(BackupHealth.NEEDS_REAUTH, state.health)
        assertTrue(state.needsAttention)
    }

    @Test
    fun `a stale revoked flag does not outlive the backup that fixed it`() {
        // Signed in again, backed up, and the flag was never cleared. The
        // success is newer, so it wins — the same rule as any other failure.
        val state = backupStateFor(
            connected = true,
            lastBackupAt = now,
            lastFailureAt = now - day,
            lastFailureMessage = "Google would not renew access to Drive",
            reauthRequired = true,
        )
        assertEquals(BackupHealth.BACKED_UP, state.health)
    }

    @Test
    fun `an ordinary failure is not mistaken for a revoked grant`() {
        val state = backupStateFor(
            connected = true,
            lastBackupAt = null,
            lastFailureAt = now,
            lastFailureMessage = "There is no room left in that Google Drive",
            reauthRequired = false,
        )
        assertEquals(BackupHealth.LAST_ATTEMPT_FAILED, state.health)
    }

    @Test
    fun `signed out still beats a revoked grant`() {
        val state = backupStateFor(
            connected = false,
            lastBackupAt = null,
            lastFailureAt = now,
            lastFailureMessage = "x",
            reauthRequired = true,
        )
        assertEquals(BackupHealth.NOT_CONNECTED, state.health)
    }

    @Test
    fun `every health has wording the screens share`() {
        assertEquals("Not backed up", BackupHealth.NOT_CONNECTED.label)
        assertEquals("No backup yet", BackupHealth.NEVER_BACKED_UP.label)
        assertEquals("Backed up", BackupHealth.BACKED_UP.label)
        assertEquals("Last backup failed", BackupHealth.LAST_ATTEMPT_FAILED.label)
        assertEquals("Sign in again", BackupHealth.NEEDS_REAUTH.label)
        assertEquals(5, BackupHealth.entries.size)
    }
}
