/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License.  You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.apache.catalina.core;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import org.junit.Assert;
import org.junit.Test;

import org.apache.catalina.Lifecycle;
import org.apache.catalina.LifecycleEvent;
import org.apache.catalina.LifecycleException;
import org.apache.catalina.LifecycleState;
import org.apache.catalina.Server;
import org.apache.catalina.startup.Tomcat;

public class TestOpenSSLLifecycleListener {

    private static final String FIPS_FAILED_MESSAGE =
            OpenSSLLifecycleListener.sm.getString("openssllistener.initializeFIPSFailed");


    @Test
    public void testFIPSModeDefault() {
        OpenSSLLifecycleListener listener = new OpenSSLLifecycleListener();
        Assert.assertEquals("off", listener.getFIPSMode());
    }


    /*
     * Not all of the systems used to run the tests support FIPS mode. This test does not depend on that support.
     * Whether it is because Java 22 is not available, the OpenSSL library is not available or FIPS mode is not
     * available, a request for FIPS mode must either result in FIPS mode being active or initialization failing.
     */
    @Test
    public void testFIPSModeRequested() {
        Server server = new StandardServer();
        OpenSSLLifecycleListener listener = new OpenSSLLifecycleListener();
        listener.setFIPSMode("on");

        // The requested mode must not be lost if the FFM based OpenSSL support is not available
        Assert.assertEquals("on", listener.getFIPSMode());

        boolean initFailed = false;
        boolean fipsModeActive = false;
        try {
            listener.lifecycleEvent(new LifecycleEvent(server, Lifecycle.BEFORE_INIT_EVENT, null));
            fipsModeActive = listener.isFIPSModeActive();
        } catch (Error e) {
            initFailed = true;
        } finally {
            listener.lifecycleEvent(new LifecycleEvent(server, Lifecycle.AFTER_DESTROY_EVENT, null));
        }

        Assert.assertTrue("FIPS mode was requested but is not active and initialization did not fail",
                initFailed || fipsModeActive);
    }


    /*
     * Every FIPS mode other than "off" must fail closed when FIPS mode cannot be provided. The Error that is thrown
     * must be the dedicated FIPS failure rather than initialization silently continuing.
     */
    @Test
    public void testAllFIPSModesFailClosed() {
        for (String mode : new String[] { "on", "require", "enter", "ON" }) {
            Server server = new StandardServer();
            OpenSSLLifecycleListener listener = new OpenSSLLifecycleListener();
            try {
                listener.setFIPSMode(mode);
                Assert.assertEquals(mode, listener.getFIPSMode());

                Error error = null;
                boolean fipsModeActive = false;
                try {
                    listener.lifecycleEvent(new LifecycleEvent(server, Lifecycle.BEFORE_INIT_EVENT, null));
                    fipsModeActive = listener.isFIPSModeActive();
                } catch (Error e) {
                    error = e;
                } finally {
                    listener.lifecycleEvent(new LifecycleEvent(server, Lifecycle.AFTER_DESTROY_EVENT, null));
                }

                if (!fipsModeActive) {
                    Assert.assertNotNull("FIPS mode [" + mode +
                            "] was requested but is not active and initialization did not fail", error);
                    Assert.assertEquals(FIPS_FAILED_MESSAGE, error.getMessage());
                }
            } finally {
                listener.setFIPSMode("off");
            }
        }
    }


    /*
     * A server configured with a listener that requests FIPS mode that cannot be provided must not initialise (and
     * therefore can never be started without FIPS mode).
     */
    @Test
    public void testServerDoesNotInitialiseWhenFIPSModeNotActive() throws Exception {
        Path tmpDir = Paths.get(System.getProperty("tomcat.test.temp", "output/tmp"));
        Files.createDirectories(tmpDir);

        Tomcat tomcat = new Tomcat();
        Path base = Files.createTempDirectory(tmpDir, "tomcat-fips-");
        tomcat.setBaseDir(base.toAbsolutePath().toString());
        tomcat.setPort(0);

        OpenSSLLifecycleListener listener = new OpenSSLLifecycleListener();
        listener.setFIPSMode("on");
        tomcat.getServer().addLifecycleListener(listener);

        try {
            LifecycleException lifecycleException = null;
            try {
                tomcat.init();
            } catch (LifecycleException e) {
                lifecycleException = e;
            }

            if (lifecycleException == null) {
                try {
                    Assert.assertTrue("Server initialised although FIPS mode was requested but is not active",
                            listener.isFIPSModeActive());
                } finally {
                    tomcat.destroy();
                }
            } else {
                Assert.assertEquals(LifecycleState.FAILED, tomcat.getServer().getState());
                Throwable cause = lifecycleException.getCause();
                Assert.assertTrue(cause instanceof Error);
                Assert.assertEquals(FIPS_FAILED_MESSAGE, cause.getMessage());
            }
        } finally {
            listener.setFIPSMode("off");
        }
    }


    /*
     * The default configuration (FIPS mode not requested) must continue to initialise and shut down without error.
     */
    @Test
    public void testFIPSModeOffInitAndDestroy() {
        for (String mode : new String[] { null, "off", "OFF" }) {
            Server server = new StandardServer();
            OpenSSLLifecycleListener listener = new OpenSSLLifecycleListener();
            listener.setFIPSMode(mode);

            listener.lifecycleEvent(new LifecycleEvent(server, Lifecycle.BEFORE_INIT_EVENT, null));
            listener.lifecycleEvent(new LifecycleEvent(server, Lifecycle.AFTER_DESTROY_EVENT, null));
        }
    }


    @Test
    public void testServerInitialisesWhenFIPSModeOff() throws Exception {
        Path tmpDir = Paths.get(System.getProperty("tomcat.test.temp", "output/tmp"));
        Files.createDirectories(tmpDir);

        Tomcat tomcat = new Tomcat();
        Path base = Files.createTempDirectory(tmpDir, "tomcat-nofips-");
        tomcat.setBaseDir(base.toAbsolutePath().toString());
        tomcat.setPort(0);

        OpenSSLLifecycleListener listener = new OpenSSLLifecycleListener();
        listener.setFIPSMode("off");
        tomcat.getServer().addLifecycleListener(listener);

        try {
            tomcat.init();
            Assert.assertEquals(LifecycleState.INITIALIZED, tomcat.getServer().getState());
        } finally {
            tomcat.destroy();
        }
    }
}
