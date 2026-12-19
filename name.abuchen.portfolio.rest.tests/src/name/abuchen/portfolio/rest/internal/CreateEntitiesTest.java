package name.abuchen.portfolio.rest.internal;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.is;

import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import name.abuchen.portfolio.model.Client;

@SuppressWarnings("nls")
public class CreateEntitiesTest
{
    private Client client;

    @Before
    public void setUp()
    {
        client = new Client();
        client.setBaseCurrency("BRL");
    }

    private static JsonObject json(String body)
    {
        return JsonParser.parseString(body.replace('\'', '"')).getAsJsonObject();
    }

    private static void assertRejected(Runnable call, String... errors)
    {
        try
        {
            call.run();
            Assert.fail("expected a validation failure");
        }
        catch (ApiException e)
        {
            assertThat(e.getStatus(), is(422));
            assertThat(e.getErrors().stream().map(error -> error.field() + " " + error.code()).toList(),
                            contains(errors));
        }
    }

    @Test
    public void testCreateInstrument()
    {
        var created = SecuritiesHandler.create(client, json(
                        "{'name':'Ethereum','currencyCode':'BRL','tickerSymbol':'ETHBRL','quoteFeed':'BINANCE'}"));

        var security = client.getSecurities().get(0);
        assertThat(security.getName(), is("Ethereum"));
        assertThat(security.getCurrencyCode(), is("BRL"));
        assertThat(security.getTickerSymbol(), is("ETHBRL"));
        assertThat(security.getFeed(), is("BINANCE"));
        assertThat(created.entity().getAsJsonObject().get("uuid").getAsString(), is(security.getUUID()));
        assertThat(created.entity().getAsJsonObject().get("quoteFeed").getAsString(), is("BINANCE"));
    }

    @Test
    public void testInstrumentDefaultsToTheBaseCurrency()
    {
        SecuritiesHandler.create(client, json("{'name':'CDB'}"));
        assertThat(client.getSecurities().get(0).getCurrencyCode(), is("BRL"));
    }

    @Test
    public void testInvalidInstrumentIsNotCreated()
    {
        assertRejected(() -> SecuritiesHandler.create(client,
                        json("{'currencyCode':'XYZ','quoteFeed':'NOPE','price':1}")), "name required",
                        "currencyCode unknown-currency", "quoteFeed invalid-value", "price unknown-field");
        assertThat(client.getSecurities().size(), is(0));
    }

    @Test
    public void testCreateAccounts()
    {
        var cash = AccountsHandler.create(client, json("{'name':'International','currencyCode':'USD'}"));
        var portfolio = PortfoliosHandler.create(client,
                        json("{'name':'Broker','referenceCashAccount':'" + cash.get("uuid").getAsString() + "'}"));

        assertThat(client.getAccounts().get(0).getCurrencyCode(), is("USD"));
        assertThat(client.getPortfolios().get(0).getReferenceAccount(), is(client.getAccounts().get(0)));
        assertThat(portfolio.get("referenceCashAccount").getAsString(), is(cash.get("uuid").getAsString()));

        AccountsHandler.create(client, json("{'name':'Caixa'}"));
        assertThat(client.getAccounts().get(1).getCurrencyCode(), is("BRL"));
    }

    @Test
    public void testInvalidAccountsAreNotCreated()
    {
        assertRejected(() -> AccountsHandler.create(client, json("{'name':' ','currencyCode':'XYZ'}")),
                        "name required", "currencyCode unknown-currency");
        assertRejected(() -> PortfoliosHandler.create(client, json("{'name':'Broker','referenceCashAccount':'x'}")),
                        "referenceCashAccount invalid-value");
        assertRejected(() -> PortfoliosHandler.create(client, json("{'name':'Broker'}")),
                        "referenceCashAccount required");
        assertThat(client.getAccounts().size(), is(0));
        assertThat(client.getPortfolios().size(), is(0));
    }

    @Test
    public void testPatchChangesTheQuoteFeed()
    {
        var created = SecuritiesHandler.create(client, json("{'name':'CDB'}"));
        var uuid = created.entity().getAsJsonObject().get("uuid").getAsString();

        SecuritiesHandler.patch(client, uuid, json("{'quoteFeed':'BCB-CDI'}"));
        assertThat(client.getSecurities().get(0).getFeed(), is("BCB-CDI"));

        SecuritiesHandler.patch(client, uuid, json("{'quoteFeed':null}"));
        assertThat(client.getSecurities().get(0).getFeed(), is("MANUAL"));

        assertRejected(() -> SecuritiesHandler.patch(client, uuid, json("{'quoteFeed':'NOPE'}")),
                        "quoteFeed invalid-value");
    }
}
