package com.jdcr.jdcraudiorecord

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

@RunWith(Parameterized::class)
class DemoChecksTest(private val name: String, private val index: Int) {
    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun cases() = checks().mapIndexed { index, check -> arrayOf<Any>(check.name, index) }
    }

    @Test fun runScenario() = runBlocking {
        val item = checks()[index]
        check(name == item.name)
        withTimeout(20_000) { item.test() }
        Unit
    }
}
