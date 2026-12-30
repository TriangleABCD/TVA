package com.tva.engine.tvbox

/**
 * Contract for the isolated QuickJS spider runner (expanded in M1/M3 with
 * quickjs-kt execution and 3-assertion self-healing verification).
 */
data class QuickJsSpiderAssertionReport(
    val homePassed: Boolean,
    val searchPassed: Boolean,
    val playUrlPassed: Boolean,
    val samplePlayUrl: String = "",
    val errorDetail: String = "",
) {
    val allPassed: Boolean
        get() = homePassed && searchPassed && playUrlPassed
}

interface QuickJsSpiderRunner {
    suspend fun runSelfHealAssertions(
        siteKey: String,
        allowedDomain: String,
        scriptCode: String,
        testKeyword: String = "流浪地球",
    ): QuickJsSpiderAssertionReport
}
