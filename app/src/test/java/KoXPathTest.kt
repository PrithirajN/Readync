package io.github.prithirajn.readync

import io.github.prithirajn.readync.source.KoXPath
import org.junit.Assert.assertEquals
import org.junit.Test

class KoXPathTest {
    @Test fun indexedBodiesReadAsPlain() {
        for (root in listOf("/body", "/body[1]")) for (body in listOf("/body", "/body[1]")) {
            assertEquals("/body/DocFragment[2]/body/div[1]/p[3]/text()[1].4", KoXPath.normalize("$root/DocFragment[2]$body/div[1]/p[3]/text()[1].4"))
        }
    }
    @Test fun chapterStart() {
        assertEquals("/body/DocFragment[5]/body", KoXPath.normalize("/body[1]/DocFragment[5]/body[1].0"))
        assertEquals("/body/DocFragment[5]/body", KoXPath.normalize("/body/DocFragment[5]/body"))
        // A second body inside isn't touched.
        assertEquals("/body/DocFragment[5]/body/div/body[1]/p", KoXPath.normalize("/body/DocFragment[5]/body/div/body[1]/p"))
    }
}
