/*
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *         http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package io.py2nium.server.gui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;

import io.py2nium.server.gui.core.ServerStartTracker;
import io.py2nium.server.gui.utils.Common;

public class ServerStartLogicTest {

    @Test
    public void parsePort_handlesValidAndInvalidInputs() {
        assertEquals(8080, Common.parsePort(null, 8080));
        assertEquals(8080, Common.parsePort("", 8080));
        assertEquals(8080, Common.parsePort("   ", 8080));
        assertEquals(8080, Common.parsePort("abc", 8080));
        assertEquals(8080, Common.parsePort("0", 8080));
        assertEquals(8080, Common.parsePort("-1", 8080));
        assertEquals(8080, Common.parsePort("65536", 8080));
        assertEquals(8080, Common.parsePort("70000", 8080));
        assertEquals(1, Common.parsePort("1", 8080));
        assertEquals(65535, Common.parsePort("65535", 8080));
        assertEquals(9090, Common.parsePort(" 9090 ", 8080));
    }

    @Test
    public void tracker_tracksLifecycleToSuccess() {
        Executor inline = Runnable::run;
        ServerStartTracker tracker = new ServerStartTracker(inline);
        List<ServerStartTracker.Snapshot> events = new ArrayList<>();
        tracker.addListener(events::add);

        long sessionId = tracker.startSession("ADB", 9090);
        assertFalse(tracker.isCancelled(sessionId));

        tracker.updateStep(sessionId, "Connecting...", "Connecting to 127.0.0.1:5555...");
        tracker.appendLog(sessionId, "✓ Connected to adbd");
        tracker.markSuccess(sessionId, "Server is running on 127.0.0.1:9090");

        ServerStartTracker.Snapshot snapshot = tracker.getCurrentSnapshot();
        assertNotNull(snapshot);
        assertEquals(ServerStartTracker.Status.SUCCESS, snapshot.status);
        assertEquals("ADB", snapshot.methodLabel);
        assertEquals(9090, snapshot.serverPort);
        assertEquals("Server is running on 127.0.0.1:9090", snapshot.resultSummary);
        assertTrue(snapshot.logText.contains("Connecting to 127.0.0.1:5555..."));
        assertTrue(snapshot.logText.contains("✓ Connected to adbd"));
        assertTrue(events.size() >= 4);

        tracker.clearSession();
        assertNull(tracker.getCurrentSnapshot());
    }

    @Test
    public void tracker_marksFailureWithHintAndIgnoresStaleSession() {
        ServerStartTracker tracker = new ServerStartTracker(Runnable::run);

        long firstSession = tracker.startSession("ADB", 8080);
        long secondSession = tracker.startSession("Root", 8081);

        assertTrue(tracker.isCancelled(firstSession));
        assertFalse(tracker.isCancelled(secondSession));

        // Updates for stale session must be ignored
        tracker.updateStep(firstSession, "Stale", "Should not appear");
        tracker.markSuccess(firstSession, "Stale success");

        tracker.markFailure(secondSession, "Root binary not found", "Set su path in Settings");
        ServerStartTracker.Snapshot snapshot = tracker.getCurrentSnapshot();
        assertNotNull(snapshot);
        assertEquals(secondSession, snapshot.sessionId);
        assertEquals(ServerStartTracker.Status.FAILED, snapshot.status);
        assertEquals("Root binary not found", snapshot.resultSummary);
        assertEquals("Set su path in Settings", snapshot.resultHint);
        assertFalse(snapshot.logText.contains("Should not appear"));
    }

    @Test
    public void tracker_cancelPreventsFurtherUpdates() {
        ServerStartTracker tracker = new ServerStartTracker(Runnable::run);
        long sessionId = tracker.startSession("ADB", 8080);

        tracker.cancelSession(sessionId);
        assertTrue(tracker.isCancelled(sessionId));

        tracker.updateStep(sessionId, "After cancel", "Ignored log");
        tracker.markSuccess(sessionId, "Should not overwrite cancel");

        ServerStartTracker.Snapshot snapshot = tracker.getCurrentSnapshot();
        assertNotNull(snapshot);
        assertEquals(ServerStartTracker.Status.FAILED, snapshot.status);
        assertEquals("Cancelled by user", snapshot.resultSummary);
        assertFalse(snapshot.logText.contains("Ignored log"));
    }
}
