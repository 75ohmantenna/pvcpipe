/*
 * SPDX-FileCopyrightText: 2026 PVCPipe contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.player.cast;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import android.app.Instrumentation;
import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Build;

import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Before;
import org.junit.Test;
import org.schabi.newpipe.DownloaderImpl;
import org.schabi.newpipe.R;
import org.schabi.newpipe.util.PermissionHelper;

import java.net.UnknownHostException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import okhttp3.Request;

/** Native NSD and permission checks on a disposable emulator with known permission state. */
public class LocalNetworkPlatformTest {
    private final Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
    private final Context context = instrumentation.getTargetContext();
    private String permissionState;

    @Before
    public void requireDisposableEmulator() {
        permissionState = InstrumentationRegistry.getArguments().getString("localNetworkState");
        assumeTrue("Pass localNetworkState=allowed or denied on a disposable AVD",
                "allowed".equals(permissionState) || "denied".equals(permissionState));
        assertTrue("Physical devices are refused",
                "ranchu".equals(Build.HARDWARE) || "goldfish".equals(Build.HARDWARE));
        assertTrue(context.getPackageName().matches(
                "org\\.seventyfiveohmantenna\\.pvcpipe"
                        + "(\\.verification\\.[a-z][a-z0-9]{1,31})?\\.debug"));
    }

    @Test
    public void deniedPermissionBlocksTheDownloaderBeforeItConnects() {
        assumeTrue("denied".equals(permissionState));
        assertTrue(Build.VERSION.SDK_INT >= 37);
        assertFalse(PermissionHelper.hasLocalNetworkPermission(context));

        final Request request = new Request.Builder().url("http://127.0.0.1:9/").build();
        final UnknownHostException error = assertThrows(UnknownHostException.class,
                () -> DownloaderImpl.getInstance().getClient().newCall(request).execute());
        assertEquals(context.getString(R.string.local_network_permission_required),
                error.getMessage());
    }

    @Test
    public void allowedPermissionDiscoversAnNsdAdvertisement() throws InterruptedException {
        assumeTrue("allowed".equals(permissionState));
        assertTrue(PermissionHelper.hasLocalNetworkPermission(context));

        final NsdManager nsd = context.getSystemService(NsdManager.class);
        final String name = "PVCPipe test " + UUID.randomUUID();
        final int port = 46899;
        final NsdServiceInfo service = new NsdServiceInfo();
        service.setServiceType("_fcast._tcp");
        service.setServiceName(name);
        service.setPort(port);
        service.setAttribute("fp", "emulator-fixture");

        final CountDownLatch resolution = new CountDownLatch(1);
        final AtomicReference<FCastDevice> resolved = new AtomicReference<>();
        final AtomicReference<String> registrationError = new AtomicReference<>();
        final AtomicReference<String> discoveryError = new AtomicReference<>();
        final NsdManager.RegistrationListener registration = new NsdManager.RegistrationListener() {
            @Override
            public void onServiceRegistered(final NsdServiceInfo info) {
            }

            @Override
            public void onRegistrationFailed(final NsdServiceInfo info, final int errorCode) {
                registrationError.set("NSD registration failed (" + errorCode + ")");
                resolution.countDown();
            }

            @Override
            public void onServiceUnregistered(final NsdServiceInfo info) {
            }

            @Override
            public void onUnregistrationFailed(final NsdServiceInfo info, final int errorCode) {
            }
        };
        final FCastDiscovery discovery = new FCastDiscovery(context, new FCastDiscovery.Listener() {
            @Override
            public void onDevicesChanged(final List<FCastDevice> devices) {
                devices.stream().filter(device -> name.equals(device.getName()))
                        .findFirst().ifPresent(device -> {
                            resolved.set(device);
                            resolution.countDown();
                        });
            }

            @Override
            public void onError(final String message) {
                discoveryError.set(message);
            }
        });
        nsd.registerService(service, NsdManager.PROTOCOL_DNS_SD, registration);
        try {
            instrumentation.runOnMainSync(discovery::start);
            assertTrue("Timed out resolving the emulator advertisement. Last discovery error: "
                    + discoveryError.get(), resolution.await(25, TimeUnit.SECONDS));
            assertNull(registrationError.get());
            final FCastDevice receiver = resolved.get();
            assertNotNull(receiver);
            assertEquals(port, receiver.getPort());
            assertFalse(receiver.getHost().isEmpty());
        } finally {
            instrumentation.runOnMainSync(discovery::close);
            if (registrationError.get() == null) {
                nsd.unregisterService(registration);
            }
        }
    }
}
