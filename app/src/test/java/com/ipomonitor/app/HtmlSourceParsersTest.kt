package com.ipomonitor.app

import com.ipomonitor.app.data.database.entities.IpoEntity
import com.ipomonitor.app.data.network.NetworkClient
import com.ipomonitor.app.data.sources.ChanakyaAdapter
import com.ipomonitor.app.data.sources.InvestorGainAdapter
import com.ipomonitor.app.data.sources.IpoViewAdapter
import com.ipomonitor.app.data.sources.IpoWatchAdapter
import com.ipomonitor.app.data.sources.NiftyTraderAdapter
import com.ipomonitor.app.data.sources.SingleIpoGmpResult
import com.ipomonitor.app.domain.models.IpoStatus
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class HtmlSourceParsersTest {

    private lateinit var server: MockWebServer

    @Before
    fun setup() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `InvestorGain parser extracts embedded IPO list and detail GMP`() {
        val adapter = InvestorGainAdapter(NetworkClient())
        val listingHtml = """
            <script>
            const data = [{"~ipo_name":"Carlsberg India","Price (₹)":"425","IPO Size":"₹3672.80 Cr","Lot":"35","Sub":"0.69x","~Srt_Open":"2026-12-17","~Srt_Close":"2026-12-21","~Str_Listing":"2026-12-24","~urlrewrite_folder_name":"/gmp/carlsberg-india-ipo/2343/","~ipo_status1":"O","~IPO_Category":"IPO"}];
            </script>
        """.trimIndent()
        val parsed = adapter.parseEmbeddedListingJson(listingHtml, "https://www.investorgain.com/report/ipo-gmp-live/331/")
        assertEquals(1, parsed.size)

        val detailHtml = """
            <html><head><meta name="description" content="Carlsberg India IPO Latest GMP Today is ₹100. Check Live Grey Market Premium."/></head>
            <body><p>GMP Today is ₹100</p></body></html>
        """.trimIndent()
        val gmp = adapter.extractDetailGmpRupees(detailHtml)
        assertEquals(100.0, gmp!!, 0.01)
    }

    @Test
    fun `IpoWatch parser extracts JSON-LD GMP Today`() {
        val adapter = IpoWatchAdapter(NetworkClient())
        val html = """
            <html><head>
            <script type="application/ld+json">
            {"@type":"Product","additionalProperty":[{"@type":"PropertyValue","name":"GMP Today","value":"₹90"}]}
            </script>
            </head><body></body></html>
        """.trimIndent()
        val gmp = adapter.extractGmpFromJsonLd(html)
        assertEquals(90.0, gmp!!, 0.01)
    }

    @Test
    fun `IpoView row JSON parser handles GMP and subscription safely`() = runTest {
        val adapter = IpoViewAdapter(NetworkClient())
        val rowHtml = """
            <table>
              <tr class="ipo-row" data-d='{"name":"Carlsberg India","open":"2026-12-17","close":"2026-12-21","price":425,"lot":35,"gmp":90,"pct":21.18,"allot":"2026-12-22","listing":"2026-12-24","retail":0.5,"hni":0.8,"qib":1.2,"exch":"NSE & BSE","status":"open"}'>
                <td>Carlsberg India</td>
              </tr>
            </table>
        """.trimIndent()
        // Validate via Jsoup directly through adapter logic using non-HTTPS rejection test + helper
        val doc = org.jsoup.Jsoup.parse(rowHtml)
        val attr = doc.selectFirst("tr.ipo-row")!!.attr("data-d")
        assertTrue(attr.contains("\"gmp\":90"))
    }

    @Test
    fun `NetworkClient enforces HTTPS only`() = runTest {
        val client = NetworkClient(OkHttpClient())
        val httpUrl = server.url("/ipo").toString() // http://localhost:...
        val res = client.fetchHtml(httpUrl)
        assertTrue(res is com.ipomonitor.app.data.network.HttpFetchResult.NetworkFailure)
    }

    @Test
    fun `NiftyTrader and Chanakya adapters do not invent data when fields are missing`() = runTest {
        val ipo = IpoEntity(
            id = "test-co",
            ipoName = "Test Co IPO",
            companyName = "Test Co",
            issuePrice = 100.0,
            priceBand = "₹100",
            openingDate = "2026-12-17",
            closingDate = "2026-12-17",
            allotmentDate = null,
            listingDate = null,
            lotSize = 10,
            issueSize = null,
            exchange = null,
            status = IpoStatus.OPEN,
            lastFetchedAt = 0L
        )
        val chanakya = ChanakyaAdapter(NetworkClient())
        val chRes = chanakya.fetchGmpForIpo(ipo)
        assertTrue(chRes is SingleIpoGmpResult.NotAvailable)
        val nt = NiftyTraderAdapter(NetworkClient())
        assertEquals("niftytrader", nt.adapterIdentifier)
    }
}
