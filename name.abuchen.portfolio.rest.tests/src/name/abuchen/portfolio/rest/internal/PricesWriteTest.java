package name.abuchen.portfolio.rest.internal;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.is;

import java.time.LocalDate;

import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import name.abuchen.portfolio.model.Client;
import name.abuchen.portfolio.model.Security;
import name.abuchen.portfolio.model.SecurityPrice;
import name.abuchen.portfolio.money.Values;

@SuppressWarnings("nls")
public class PricesWriteTest
{
    private Client client;
    private Security deposit;

    @Before
    public void setUp()
    {
        client = new Client();
        deposit = new Security("Deposit", "BRL");
        deposit.addPrice(new SecurityPrice(LocalDate.of(2026, 12, 5), Values.Quote.factorize(22.02)));
        deposit.addPrice(new SecurityPrice(LocalDate.of(2026, 12, 6), Values.Quote.factorize(22.03)));
        client.addSecurity(deposit);
    }

    private static JsonObject json(String body)
    {
        return JsonParser.parseString(body.replace('\'', '"')).getAsJsonObject();
    }

    @Test
    public void testMergeByDate()
    {
        var result = PricesHandler.patch(client, deposit.getUUID(), json(
                        "{'prices':[{'date':'2026-12-17','value':22.13252248},{'date':'2026-12-05','value':null},"
                                        + "{'date':'2026-12-06','value':22.03},{'date':'2026-12-01','value':null}]}"));

        assertThat(result.set(), is(1));
        assertThat(result.removed(), is(1));
        assertThat(deposit.getPrices().stream().map(SecurityPrice::getDate).toList(),
                        contains(LocalDate.of(2026, 12, 6), LocalDate.of(2026, 12, 17)));
        assertThat(deposit.getSecurityPrice(LocalDate.of(2026, 12, 17)).getValue(), is(2213252248L));

        var items = PricesHandler.list(client, deposit.getUUID()).getAsJsonObject().getAsJsonArray("items");
        assertThat(items.get(1).getAsJsonObject().get("value").getAsBigDecimal().toPlainString(), is("22.13252248"));
    }

    @Test
    public void testNothingIsAppliedWhenOneEntryIsWrong()
    {
        try
        {
            PricesHandler.patch(client, deposit.getUUID(), json("{'prices':[{'date':'2026-12-17','value':1},"
                            + "{'date':'2026-12-17','value':2},{'date':'17/12/2026','value':-1},{'date':'2026-12-18'}],"
                            + "'source':'x'}"));
            Assert.fail("expected a validation failure");
        }
        catch (ApiException e)
        {
            assertThat(e.getStatus(), is(422));
            assertThat(e.getErrors().stream().map(error -> error.field() + " " + error.code()).toList(), contains(
                            "source unknown-field", "prices[1].date invalid-value", "prices[2].date invalid-value",
                            "prices[2].value invalid-range", "prices[3].value required"));
        }
        assertThat(deposit.getPrices().size(), is(2));
    }
}
