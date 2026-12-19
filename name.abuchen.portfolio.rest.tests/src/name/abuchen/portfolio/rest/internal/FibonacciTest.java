package name.abuchen.portfolio.rest.internal;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.is;

import java.time.LocalDate;

import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;

import name.abuchen.portfolio.model.Client;
import name.abuchen.portfolio.model.Security;
import name.abuchen.portfolio.model.SecurityPrice;
import name.abuchen.portfolio.money.Values;

@SuppressWarnings("nls")
public class FibonacciTest
{
    private Client client;
    private Security security;

    @Before
    public void setUp()
    {
        client = new Client();
        security = new Security("Coin", "BRL");
        security.addPrice(new SecurityPrice(LocalDate.of(2026, 1, 2), Values.Quote.factorize(100)));
        security.addPrice(new SecurityPrice(LocalDate.of(2026, 3, 2), Values.Quote.factorize(200)));
        security.addPrice(new SecurityPrice(LocalDate.of(2026, 4, 1), Values.Quote.factorize(150)));
        client.addSecurity(security);
    }

    @Test
    public void testLevelsFromTheEndOfTheMove()
    {
        // 2026-01-04 falls back to the price of 2026-01-02
        var json = FibonacciHandler.levels(client, security.getUUID(), "2026-01-04", "2026-03-02");

        assertThat(json.getAsJsonObject("start").get("date").getAsString(), is("2026-01-02"));
        assertThat(json.getAsJsonArray("levels").asList().stream()
                        .map(l -> l.getAsJsonObject().get("value").getAsBigDecimal().toPlainString()).toList(),
                        contains("200", "176.4", "161.8", "150", "138.2", "121.4", "100"));
        assertThat(json.getAsJsonObject("latest").get("retracement").getAsBigDecimal().toPlainString(), is("0.5"));
    }

    @Test
    public void testDatesAreValidated()
    {
        try
        {
            FibonacciHandler.levels(client, security.getUUID(), "2025-12-01", "2025-11-01");
            Assert.fail("expected a bad request");
        }
        catch (ApiException e)
        {
            assertThat(e.getStatus(), is(400));
            assertThat(e.getErrors().stream().map(error -> error.field() + " " + error.code()).toList(),
                            contains("to invalid-range", "from invalid-value", "to invalid-value"));
        }
    }
}
