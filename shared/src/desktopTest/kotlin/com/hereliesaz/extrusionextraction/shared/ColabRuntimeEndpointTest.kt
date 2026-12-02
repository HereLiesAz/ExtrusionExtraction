package com.hereliesaz.extrusionextraction.shared

import kotlin.test.*

class ColabRuntimeEndpointTest {
    @Test fun acceptsTheColabOriginAndItsSubdomains() {
        for(url in listOf("https://colab.research.google.com","https://colab.research.google.com/","https://COLAB.research.google.com:443/tun/m/m-s-abc",
            "https://8080-m-s-abc.colab.research.google.com","https://a.b.colab.research.google.com/x"))
            assertEquals(url.trimEnd('/'),validatedColabRuntimeUrl(url),url)
    }

    @Test fun rejectsWideUserContentAndApiHostsThatWereOnceAllowed() {
        for(url in listOf("https://googleusercontent.com","https://lh3.googleusercontent.com","https://foo.googleapis.com",
            "https://googleapis.com","https://storage.googleapis.com/bucket","https://drive.google.com","https://research.google.com",
            "https://google.com","https://colab.googleusercontent.com"))
            assertFailsWith<IllegalArgumentException>(url) { validatedColabRuntimeUrl(url) }
    }

    @Test fun rejectsLookalikeAndTrickHosts() {
        for(url in listOf("https://colab.research.google.com.evil.example","https://evilcolab.research.google.com.example",
            "https://notcolab.research.google.com.attacker.net","https://colab.research.google.com@evil.example",
            "https://evil.example/colab.research.google.com","https://evil.example#colab.research.google.com",
            "https://evil.example?x=.colab.research.google.com","https://xcolab.research.google.com.evil.example"))
            assertFailsWith<IllegalArgumentException>(url) { validatedColabRuntimeUrl(url) }
        assertFalse(isColabRuntimeHost("fakecolab.research.google.com"),"A suffix without the dot boundary must not match.")
        assertTrue(isColabRuntimeHost("x.colab.research.google.com"))
    }

    @Test fun keepsTheStrictTransportChecks() {
        for(url in listOf("http://colab.research.google.com","ftp://colab.research.google.com","https://colab.research.google.com:8443",
            "https://user:pw@colab.research.google.com","https://user@colab.research.google.com","https://colab.research.google.com?x=1",
            "https://colab.research.google.com/#frag","https://colab.research.google.com:80","","not a url","https://"))
            assertFailsWith<IllegalArgumentException>("'$url'") { validatedColabRuntimeUrl(url) }
    }
}
