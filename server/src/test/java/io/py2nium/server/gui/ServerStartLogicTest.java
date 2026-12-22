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

import androidx.annotation.NonNull;

import org.junit.Test;

import java.net.InetAddress;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicInteger;

import io.py2nium.server.gui.core.AdbMdnsDiscovery;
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

    @Test
    public void mdnsCoordinator_serializesResolvesAndSkipsStaleAndDuplicateServices() throws Exception {
        InetAddress localIp = InetAddress.getByName("192.168.10.46");
        Map<String, Integer> portsByService = new HashMap<>();
        portsByService.put("adb-BRB00060175-tY8YuY", 33095);
        portsByService.put("adb-BRB00060175-tY8YuY (2)", 41235);
        Set<Integer> listeningPorts = new HashSet<>(Collections.singletonList(41235));

        AtomicInteger inFlight = new AtomicInteger(0);
        AtomicInteger maxInFlight = new AtomicInteger(0);
        AtomicInteger resolveCalls = new AtomicInteger(0);
        List<String> logs = new ArrayList<>();

        AdbMdnsDiscovery.ResolveCoordinator<String> coordinator =
                new AdbMdnsDiscovery.ResolveCoordinator<>(
                        (service, name, type, callback) -> {
                            int current = inFlight.incrementAndGet();
                            maxInFlight.updateAndGet(prev -> Math.max(prev, current));
                            resolveCalls.incrementAndGet();
                            try {
                                Integer port = portsByService.get(name);
                                callback.onResolved(name, type, localIp, port != null ? port : -1);
                            } finally {
                                inFlight.decrementAndGet();
                            }
                        },
                        new AdbMdnsDiscovery.EndpointChecker() {
                            @Override
                            public boolean isLocalAddress(@NonNull InetAddress address) {
                                return localIp.equals(address);
                            }

                            @Override
                            public boolean isPortListening(@NonNull InetAddress address, int port) {
                                return listeningPorts.contains(port);
                            }
                        },
                        (task, delayMs) -> () -> {},
                        logs::add,
                        null,
                        3,
                        10L,
                        500L
                );

        String type = "_adb-tls-connect._tcp.";
        coordinator.onServiceFound("s1", "adb-BRB00060175-tY8YuY", type);
        coordinator.onServiceFound("s1-dup", "adb-BRB00060175-tY8YuY", "_adb-tls-connect._tcp");
        coordinator.onServiceFound("s2", "adb-BRB00060175-tY8YuY (2)", type);
        coordinator.onServiceFound("s2-dup", "adb-BRB00060175-tY8YuY (2)", type);

        AdbMdnsDiscovery.Endpoint result = coordinator.awaitResult(500L);
        assertNotNull(result);
        assertEquals("adb-BRB00060175-tY8YuY (2)", result.serviceName);
        assertEquals("192.168.10.46", result.host);
        assertEquals(41235, result.port);
        assertEquals(1, maxInFlight.get());
        assertEquals(2, resolveCalls.get());
        assertTrue(logs.stream().anyMatch(l -> l.contains("33095")));
    }

    @Test
    public void mdnsCoordinator_retriesOnFailureAlreadyActive() throws Exception {
        InetAddress localIp = InetAddress.getByName("192.168.10.46");
        AtomicInteger attempts = new AtomicInteger(0);
        List<Runnable> scheduledRetries = new ArrayList<>();

        AdbMdnsDiscovery.ResolveCoordinator<String> coordinator =
                new AdbMdnsDiscovery.ResolveCoordinator<>(
                        (service, name, type, callback) -> {
                            if (attempts.incrementAndGet() == 1) {
                                callback.onFailed(AdbMdnsDiscovery.FAILURE_ALREADY_ACTIVE);
                            } else {
                                callback.onResolved(name, type, localIp, 42001);
                            }
                        },
                        new AdbMdnsDiscovery.EndpointChecker() {
                            @Override
                            public boolean isLocalAddress(@NonNull InetAddress address) {
                                return true;
                            }

                            @Override
                            public boolean isPortListening(@NonNull InetAddress address, int port) {
                                return true;
                            }
                        },
                        (task, delayMs) -> {
                            if (delayMs == 10L) {
                                scheduledRetries.add(task);
                            }
                            return () -> {};
                        },
                        null,
                        null,
                        3,
                        10L,
                        500L
                );

        coordinator.onServiceFound("s1", "adb-device", "_adb-tls-connect._tcp.");
        assertEquals(1, attempts.get());
        assertEquals(1, scheduledRetries.size());

        scheduledRetries.get(0).run();

        AdbMdnsDiscovery.Endpoint result = coordinator.awaitResult(500L);
        assertNotNull(result);
        assertEquals(2, attempts.get());
        assertEquals(42001, result.port);
    }

    @Test
    public void mdnsCoordinator_ignoresRemoteHostAndAllowsRediscoveryAfterLost() throws Exception {
        InetAddress remoteIp = InetAddress.getByName("192.168.10.99");
        InetAddress localIp = InetAddress.getByName("192.168.10.46");
        AtomicInteger attempts = new AtomicInteger(0);

        AdbMdnsDiscovery.ResolveCoordinator<String> coordinator =
                new AdbMdnsDiscovery.ResolveCoordinator<>(
                        (service, name, type, callback) -> {
                            if (attempts.incrementAndGet() == 1) {
                                callback.onResolved(name, type, remoteIp, 43001);
                            } else {
                                callback.onResolved(name, type, localIp, 43002);
                            }
                        },
                        new AdbMdnsDiscovery.EndpointChecker() {
                            @Override
                            public boolean isLocalAddress(@NonNull InetAddress address) {
                                return localIp.equals(address);
                            }

                            @Override
                            public boolean isPortListening(@NonNull InetAddress address, int port) {
                                return port == 43002;
                            }
                        },
                        (task, delayMs) -> () -> {},
                        null,
                        null,
                        3,
                        10L,
                        500L
                );

        String type = "_adb-tls-connect._tcp.";
        coordinator.onServiceFound("remote", "adb-device", type);
        assertNull(coordinator.awaitResult(10L));
        assertEquals(1, attempts.get());

        // Duplicate while still seen is ignored
        coordinator.onServiceFound("dup", "adb-device", type);
        assertEquals(1, attempts.get());

        // After onServiceLost, same service name can be rediscovered and resolved
        coordinator.onServiceLost("adb-device", type);
        coordinator.onServiceFound("local", "adb-device", type);

        AdbMdnsDiscovery.Endpoint result = coordinator.awaitResult(500L);
        assertNotNull(result);
        assertEquals("192.168.10.46", result.host);
        assertEquals(43002, result.port);
        assertEquals(2, attempts.get());
    }
}
