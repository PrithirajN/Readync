package io.github.prithirajn.readync.data

import org.junit.Test

/**
 * Snapshot is a data class with a couple of hundred fields, and Java and Android refuse a method
 * whose arguments take more than 255 slots (a Long takes two). Its defaults constructor and
 * copy$default carry every field plus bit masks, so they hit the limit first: in 4.31-4.33.0 the
 * app couldn't start ("Too many arguments in method signature"). Loading the class fails the same
 * way here, so run this (./gradlew :app:testFullDebugUnitTest) after adding fields to Snapshot;
 * new fields belong in a group like [MangaLinks].
 */
class SnapshotLimitTest {
    @Test
    fun snapshotLoads() {
        val c = Class.forName("io.github.prithirajn.readync.data.Snapshot")
        val worst = (c.declaredConstructors.map { it.parameterTypes } + c.declaredMethods.map { it.parameterTypes })
            .maxOf { types -> 1 + types.sumOf { if (it == java.lang.Long.TYPE || it == java.lang.Double.TYPE) 2 else 1 as Int } }
        check(worst <= 250) { "Snapshot's biggest method takes $worst argument slots (Android's limit is 255): group some fields" }
    }
}
