package com.droiddeck.launcher.core

import java.net.InetSocketAddress
import java.net.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DownloadSourceProxyTest {
    @Test fun hostAndPortBecomeAnHttpProxy() {
        val proxy = DownloadSource.proxyOf("127.0.0.1:9910")
        assertEquals(Proxy.Type.HTTP, proxy?.type())
        val address = proxy?.address() as InetSocketAddress
        assertEquals("127.0.0.1", address.hostString)
        assertEquals(9910, address.port)
    }

    @Test fun missingOrInvalidPortIsIgnored() {
        assertNull(DownloadSource.proxyOf(""))
        assertNull(DownloadSource.proxyOf("127.0.0.1"))
        assertNull(DownloadSource.proxyOf("127.0.0.1:"))
        assertNull(DownloadSource.proxyOf("127.0.0.1:notaport"))
    }

    @Test fun normalizationAcceptsSchemeAndTrailingSlash() {
        assertEquals("127.0.0.1:9910", DownloadSource.normalizeProxy(" http://127.0.0.1:9910/ "))
        assertEquals("192.168.1.2:8080", DownloadSource.normalizeProxy("192.168.1.2:8080"))
    }

    @Test fun invalidInputDisablesTheProxy() {
        assertEquals("", DownloadSource.normalizeProxy(""))
        assertEquals("", DownloadSource.normalizeProxy("127.0.0.1"))
        assertEquals("", DownloadSource.normalizeProxy("127.0.0.1:70000"))
        assertEquals("", DownloadSource.normalizeProxy("http://127.0.0.1:notaport"))
    }

    @Test fun droidDeckReleasesLeadToTheirCopies() {
        val old = "https://github.com/Droid-Deck/DroidDeck-Components/releases/download/"
        assertEquals("https://github.com/Alway-L/AriseOS/releases/download/fex-2612-r34/fex.tzst",
            DownloadSource.moved(old + "fex-2612-r34/fex.tzst"))
        assertEquals("https://gitlab.com/droiddeck/DroidDeck-Components/-/releases/system-libraries-v1/downloads/K-Lite.exe",
            DownloadSource.moved(old + "system-libraries-v1/K-Lite.exe"))
        assertEquals("https://gitlab.com/api/v4/projects/90847639/packages/generic/release-files/linux-nightly/DD-dxvk-3.2.1%2B14-nightly.wcp",
            DownloadSource.moved(old + "linux-nightly/DD-dxvk-3.2.1+14-nightly.wcp"))
        val other = "https://github.com/The412Banner/Nightlies/releases/download/x/y.wcp"
        assertEquals(other, DownloadSource.moved(other))
    }
}
