/*
 * SimFone MDM
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm.odoo;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;

public class FormatsTest {
    @Rule
    public TemporaryFolder temp = new TemporaryFolder();

    @Test
    public void serverAddresses() {
        assertTrue(Formats.isServer("https://simfone.org", false));
        assertTrue(Formats.isServer("https://mdm.simfone.org:8443", false));
        for (String bad : new String[]{null, "", "http://simfone.org", "https://", "https://simfone.org/", "https://a/b",
                "https://a@b.org", "https://a.org#x", "https://a.org?x", "https://A.org", "https://a.org:", "https://.a",
                "https://a.org\n", "ftp://a.org", "http://127.0.0.1:8300", "HTTPS://a.org", "https://a.org:123456"}) {
            assertFalse(bad, Formats.isServer(bad, false));
        }
        assertTrue(Formats.isServer("http://127.0.0.1:8300", true));
        assertFalse(Formats.isServer("http://127.0.0.1.evil.org", true));
        assertFalse(Formats.isServer("http://10.0.0.1:8300", true));
        assertFalse(Formats.isServer("http://localhost:8300", true));
    }

    @Test
    public void paths() {
        assertTrue(Formats.PATH.matcher("/mdm/v1/apk/7").matches());
        for (String bad : new String[]{"", "/", "mdm", "//evil.org/a", "/a/../b", "https://evil.org/a", "/a?b", "/a#b",
                "/a%2e", "/a b", "/a\n", "/@evil"}) {
            assertFalse(bad, Formats.PATH.matcher(bad).matches());
        }
    }

    @Test
    public void packages() {
        assertTrue(Formats.PACKAGE.matcher("com.busycall.app_2").matches());
        for (String bad : new String[]{"", "com", "com.", ".com.a", "com..a", "com.1a", "com.a;b", "com.a b", "com.é"}) {
            assertFalse(bad, Formats.PACKAGE.matcher(bad).matches());
        }
    }

    @Test
    public void fileNames() throws IOException {
        File folder = temp.newFolder("SimFone");
        assertEquals(new File(folder, "List (2)_a-b.txt"), SimFoneFolder.file(folder, "List (2)_a-b.txt"));
        assertNotNull(SimFoneFolder.file(folder, "a..b"));
        for (String bad : new String[]{null, "", ".", "..", ".hidden", "../x", "a/b", "a\\b", "/etc/hosts", "a\0b", "a\nb",
                "a:b", "é", new String(new char[101]).replace('\0', 'a')}) {
            assertNull(bad, SimFoneFolder.file(folder, bad));
        }
    }

    @Test
    public void symbolicLinksDontLeaveTheFolder() throws IOException {
        // Java doesn't follow links in canonical paths on Windows; on Linux (CI) and Android it does
        org.junit.Assume.assumeFalse(System.getProperty("os.name").startsWith("Windows"));
        File folder = temp.newFolder("SimFone");
        Files.createSymbolicLink(new File(folder, "link").toPath(), temp.newFile("secret").toPath());
        assertNull(SimFoneFolder.file(folder, "link"));
    }
}
