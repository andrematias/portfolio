package name.abuchen.portfolio.rest.internal;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.comparesEqualTo;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.is;

import java.math.BigDecimal;

import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import name.abuchen.portfolio.model.Account;
import name.abuchen.portfolio.model.AccountTransaction;
import name.abuchen.portfolio.model.Client;
import name.abuchen.portfolio.model.Portfolio;
import name.abuchen.portfolio.model.PortfolioTransaction;
import name.abuchen.portfolio.model.Security;
import name.abuchen.portfolio.model.Transaction;
import name.abuchen.portfolio.money.Money;

@SuppressWarnings("nls")
public class TransferWriteTest
{
    private Client client;
    private Account real;
    private Account dollar;
    private Portfolio broker;
    private Portfolio other;
    private Security etf;

    @Before
    public void setUp()
    {
        client = new Client();
        real = new Account("Real");
        real.setCurrencyCode("BRL");
        client.addAccount(real);
        dollar = new Account("Dollar");
        dollar.setCurrencyCode("USD");
        client.addAccount(dollar);

        broker = new Portfolio("Broker");
        broker.setReferenceAccount(real);
        client.addPortfolio(broker);
        other = new Portfolio("Other");
        other.setReferenceAccount(real);
        client.addPortfolio(other);

        etf = new Security("ETF", "USD");
        client.addSecurity(etf);
    }

    private static JsonObject json(String body)
    {
        return JsonParser.parseString(body.replace('\'', '"')).getAsJsonObject();
    }

    @Test
    public void testForeignBuyRecordsTheGrossValueInTheInstrumentCurrency()
    {
        var created = TransactionsHandler.createTrade(client, broker.getUUID(), json("{'type':'buy',"
                        + "'date':'2026-12-19','instrument':'" + etf.getUUID()
                        + "','shares':2,'amount':580,'fees':10,'exchangeRate':5.70}"));

        var buy = broker.getTransactions().get(0);
        assertThat(buy.getMonetaryAmount(), is(Money.of("BRL", 58000)));
        var gross = buy.getUnit(Transaction.Unit.Type.GROSS_VALUE).orElseThrow();
        assertThat(gross.getAmount(), is(Money.of("BRL", 57000)));
        assertThat(gross.getForex(), is(Money.of("USD", 10000)));
        assertThat(created.entity().getAsJsonObject("grossValue").get("value").getAsBigDecimal(),
                        comparesEqualTo(new BigDecimal("100")));
    }

    @Test
    public void testForeignBuyWithoutRateIsRefused()
    {
        try
        {
            TransactionsHandler.createTrade(client, broker.getUUID(), json("{'type':'buy','date':'2026-12-19',"
                            + "'instrument':'" + etf.getUUID() + "','shares':2,'amount':580}"));
            Assert.fail("expected a validation failure");
        }
        catch (ApiException e)
        {
            assertThat(e.getErrors().get(0).code(), is("currency-mismatch"));
        }
        assertThat(broker.getTransactions().size(), is(0));
    }

    @Test
    public void testDeliveryMovesSharesWithoutCash()
    {
        TransactionsHandler.createTrade(client, broker.getUUID(), json("{'type':'delivery-inbound',"
                        + "'date':'2026-12-19','instrument':'" + etf.getUUID() + "','shares':3,'amount':300}"));

        var delivery = broker.getTransactions().get(0);
        assertThat(delivery.getType(), is(PortfolioTransaction.Type.DELIVERY_INBOUND));
        assertThat(delivery.getMonetaryAmount(), is(Money.of("USD", 30000)));
        assertThat(real.getTransactions().size(), is(0));
    }

    @Test
    public void testCashTransferBetweenCurrencies()
    {
        var created = TransactionsHandler.createCashTransfer(client, json("{'from':'" + real.getUUID() + "','to':'"
                        + dollar.getUUID() + "','date':'2026-12-19','amount':570,'targetAmount':100}"));

        assertThat(real.getTransactions().get(0).getType(), is(AccountTransaction.Type.TRANSFER_OUT));
        assertThat(real.getTransactions().get(0).getMonetaryAmount(), is(Money.of("BRL", 57000)));
        assertThat(dollar.getTransactions().get(0).getMonetaryAmount(), is(Money.of("USD", 10000)));
        assertThat(created.entity().getAsJsonObject("target").getAsJsonObject("counterCashAccount").get("name")
                        .getAsString(), is("Real"));

        // deleting one leg takes the other along
        TransactionsHandler.deleteCash(client, dollar.getUUID(), dollar.getTransactions().get(0).getUUID());
        assertThat(real.getTransactions().size(), is(0));
    }

    @Test
    public void testCashTransferChecks()
    {
        try
        {
            TransactionsHandler.createCashTransfer(client, json("{'from':'" + real.getUUID() + "','to':'"
                            + real.getUUID() + "','date':'2026-12-19','amount':1,'targetAmount':1}"));
            Assert.fail("expected a validation failure");
        }
        catch (ApiException e)
        {
            assertThat(e.getErrors().stream().map(error -> error.field() + " " + error.code()).toList(),
                            contains("to invalid-value", "targetAmount invalid-value"));
        }
    }

    @Test
    public void testInvestmentTransfer()
    {
        var created = TransactionsHandler.createInvestmentTransfer(client, json("{'from':'" + broker.getUUID()
                        + "','to':'" + other.getUUID() + "','date':'2026-12-19','instrument':'" + etf.getUUID()
                        + "','shares':1.5,'amount':150}"));

        assertThat(broker.getTransactions().get(0).getType(), is(PortfolioTransaction.Type.TRANSFER_OUT));
        assertThat(other.getTransactions().get(0).getType(), is(PortfolioTransaction.Type.TRANSFER_IN));
        assertThat(other.getTransactions().get(0).getMonetaryAmount(), is(Money.of("USD", 15000)));
        assertThat(created.entity().getAsJsonObject("source").getAsJsonObject("counterInvestmentAccount")
                        .get("name").getAsString(), is("Other"));
    }
}
