package io.github.himanshujain112.skytaps.ime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM tests for the pure lifecycle tracker behind [SkyTapsIME].
 *
 * The tracker must never report a connection as live after it was finished, stale or the
 * service was destroyed, and it must ignore events that belong to an older generation.
 */
class IMEStateTrackerTest {

    @Test
    fun `starts unavailable and becomes idle when the service is created`() {
        val tracker = IMEStateTracker()
        assertEquals(IMEState.Unavailable, tracker.snapshot.value.state)
        assertFalse(tracker.snapshot.value.hasConnection)

        tracker.onServiceCreated()
        assertEquals(IMEState.Idle, tracker.snapshot.value.state)
        assertFalse(tracker.snapshot.value.hasConnection)
        assertEquals(0L, tracker.snapshot.value.lastGeneration)
    }

    @Test
    fun `input started reports ready with connection and generation`() {
        val tracker = IMEStateTracker()
        tracker.onServiceCreated()

        tracker.onInputStarted(editorId = 42, generation = 7L, hint = "typing")

        val snapshot = tracker.snapshot.value
        assertEquals(IMEState.Ready, snapshot.state)
        assertTrue(snapshot.hasConnection)
        assertEquals(42, snapshot.editorId)
        assertEquals(7L, snapshot.lastGeneration)
        assertEquals("typing", snapshot.lastError)
    }

    @Test
    fun `input finished returns to idle only for the current generation`() {
        val tracker = IMEStateTracker()
        tracker.onServiceCreated()
        tracker.onInputStarted(7, 7L)

        // A late event from an older generation must not end the live session.
        tracker.onInputFinished(3L)
        assertEquals(IMEState.Ready, tracker.snapshot.value.state)
        assertTrue(tracker.snapshot.value.hasConnection)

        tracker.onInputFinished(7L)
        assertEquals(IMEState.Idle, tracker.snapshot.value.state)
        assertFalse(tracker.snapshot.value.hasConnection)
    }

    @Test
    fun `stale connection is reported with the reason and does not affect older generations`() {
        val tracker = IMEStateTracker()
        tracker.onServiceCreated()
        tracker.onInputStarted(9, 11L)

        tracker.onConnectionStale(5L, "old generation")
        assertEquals(IMEState.Ready, tracker.snapshot.value.state)

        tracker.onConnectionStale(11L, "target app changed")
        val snapshot = tracker.snapshot.value
        assertEquals(IMEState.Stale, snapshot.state)
        assertFalse(snapshot.hasConnection)
        assertEquals("target app changed", snapshot.lastError)
        assertEquals(11L, snapshot.lastGeneration)
    }

    @Test
    fun `destroy clears editor and generation and keeps the reason`() {
        val tracker = IMEStateTracker()
        tracker.onServiceCreated()
        tracker.onInputStarted(9, 11L)

        tracker.onServiceDestroyed("service killed")

        val snapshot = tracker.snapshot.value
        assertEquals(IMEState.Destroyed, snapshot.state)
        assertFalse(snapshot.hasConnection)
        assertEquals(0, snapshot.editorId)
        assertEquals(0L, snapshot.lastGeneration)
        assertEquals("service killed", snapshot.lastError)
    }

    @Test
    fun `errors are recorded and never override a destroyed service`() {
        val tracker = IMEStateTracker()
        tracker.onServiceCreated()

        tracker.markError("connection lost", "reopen the field")
        val failed = tracker.snapshot.value
        assertTrue(failed.state is IMEState.Failed)
        assertEquals("connection lost", (failed.state as IMEState.Failed).message)
        assertEquals("reopen the field", failed.state.hint)

        tracker.onServiceDestroyed("gone")
        tracker.markError("too late")
        assertEquals(IMEState.Destroyed, tracker.snapshot.value.state)
        assertNull((tracker.snapshot.value.state as? IMEState.Failed)?.message)
    }

    @Test
    fun `snapshot value reflects each transition synchronously`() {
        val tracker = IMEStateTracker()
        assertEquals(IMEState.Unavailable, tracker.snapshot.value.state)

        tracker.onServiceCreated()
        assertEquals(IMEState.Idle, tracker.snapshot.value.state)

        tracker.onInputStarted(3, 2L)
        assertEquals(IMEState.Ready, tracker.snapshot.value.state)
        assertEquals(3, tracker.snapshot.value.editorId)
        assertEquals(2L, tracker.snapshot.value.lastGeneration)

        tracker.onInputFinished(2L)
        assertEquals(IMEState.Idle, tracker.snapshot.value.state)
        assertFalse(tracker.snapshot.value.hasConnection)

        tracker.onServiceDestroyed("done")
        assertEquals(IMEState.Destroyed, tracker.snapshot.value.state)
    }
}