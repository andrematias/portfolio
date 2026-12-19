package name.abuchen.portfolio.online.impl;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.comparesEqualTo;
import static org.hamcrest.Matchers.is;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;

import org.junit.Assert;
import org.junit.Test;

import name.abuchen.portfolio.model.LatestSecurityPrice;
import name.abuchen.portfolio.model.Security;
import name.abuchen.portfolio.model.SecurityProperty;
import name.abuchen.portfolio.online.QuoteFeedData;

@SuppressWarnings("nls")
public class BCBCDIQuoteFeedTest
{
    private static final String RATES = """
                    [{"data":"15/12/2026","valor":"0.050788"},{"data":"16/12/2026","valor":"0.050788"},
                     {"data":"17/12/2026","valor":"0.050788"}]""";

    @Test
    public void testAccruesEachBusinessDayFromTheStartPrice() throws IOException
    {
        var data = new QuoteFeedData();

        var last = BCBCDIQuoteFeed.accrue(new BigDecimal("22.098834704597"), BigDecimal.valueOf(100), RATES, data);

        var prices = data.getLatestPrices();
        assertThat(prices.size(), is(3));
        assertThat(prices.get(0).getDate(), is(LocalDate.of(2026, 12, 15)));
        // the same prices as a deposit priced at 100% of the CDI elsewhere, to the 8th decimal
        assertThat(prices.get(0).getValue(), is(2211005826L));
        assertThat(prices.get(2).getValue(), is(2213252248L));
        assertThat(last.setScale(8, java.math.RoundingMode.HALF_UP), comparesEqualTo(new BigDecimal("22.13252248")));
        assertThat(prices.get(2).getHigh(), is(LatestSecurityPrice.NOT_AVAILABLE));
    }

    @Test
    public void testAppliesThePercentageOfTheCDI() throws IOException
    {
        var data = new QuoteFeedData();

        BCBCDIQuoteFeed.accrue(BigDecimal.ONE, BigDecimal.valueOf(110), "[{\"data\":\"15/12/2026\",\"valor\":\"0.05\"}]",
                        data);

        // 1 x (1 + 0.05% x 110%)
        assertThat(data.getLatestPrices().get(0).getValue(), is(100055000L));
    }

    @Test
    public void testRejectsAnUnexpectedResponse()
    {
        for (var body : new String[] { "{\"erro\":{}}", "[{\"data\":\"x\",\"valor\":\"1\"}]",
                        "[{\"data\":\"16/12/2026\",\"valor\":\"1\"},{\"data\":\"15/12/2026\",\"valor\":\"1\"}]" })
        {
            try
            {
                BCBCDIQuoteFeed.accrue(BigDecimal.ONE, BigDecimal.valueOf(100), body, new QuoteFeedData());
                Assert.fail("expected an error for " + body);
            }
            catch (IOException expected)
            {
                // the response is reported, not turned into prices
            }
        }
    }

    @Test
    public void testPercentDefaultsTo100AndRejectsNonsense()
    {
        var security = new Security("CDB", "BRL");
        assertThat(BCBCDIQuoteFeed.percent(security).orElseThrow(), comparesEqualTo(BigDecimal.valueOf(100)));

        security.setPropertyValue(SecurityProperty.Type.FEED, BCBCDIQuoteFeed.CDI_PERCENT, "110,5");
        assertThat(BCBCDIQuoteFeed.percent(security).orElseThrow(), comparesEqualTo(new BigDecimal("110.5")));

        security.setPropertyValue(SecurityProperty.Type.FEED, BCBCDIQuoteFeed.CDI_PERCENT, "abc");
        assertThat(BCBCDIQuoteFeed.percent(security).isEmpty(), is(true));
        security.setPropertyValue(SecurityProperty.Type.FEED, BCBCDIQuoteFeed.CDI_PERCENT, "-5");
        assertThat(BCBCDIQuoteFeed.percent(security).isEmpty(), is(true));
    }

    @Test
    public void testWithoutAPriceThereIsNothingToStartFrom()
    {
        var data = new BCBCDIQuoteFeed().getHistoricalQuotes(new Security("CDB", "BRL"), false);
        assertThat(data.getErrors().size(), is(1));
        assertThat(data.getLatestPrices().isEmpty(), is(true));
    }
}
