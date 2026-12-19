package name.abuchen.portfolio.rest.internal;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.is;

import java.time.LocalDateTime;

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
import name.abuchen.portfolio.money.Values;

@SuppressWarnings("nls")
public class TransactionWriteTest
{
    private Client client;
    private Account cash;
    private Portfolio portfolio;
    private Security fund;
    private Security foreign;

    @Before
    public void setUp()
    {
        client = new Client();
        cash = new Account("Cash");
        cash.setCurrencyCode("BRL");
        client.addAccount(cash);

        portfolio = new Portfolio("Broker");
        portfolio.setReferenceAccount(cash);
        client.addPortfolio(portfolio);

        fund = new Security("Fund", "BRL");
        client.addSecurity(fund);
        foreign = new Security("Foreign", "USD");
        client.addSecurity(foreign);
    }

    private static JsonObject json(String body)
    {
        return JsonParser.parseString(body.replace('\'', '"')).getAsJsonObject();
    }

    private void assertRejected(Runnable call, String... errors)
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
    public void testCreateDeposit()
    {
        var created = TransactionsHandler.createCash(client, cash.getUUID(),
                        json("{'type':'deposit','date':'2026-12-19','amount':5041.54,'note':'contribution'}"));

        assertThat(created.ownerName(), is("Cash"));
        var transaction = cash.getTransactions().get(0);
        assertThat(transaction.getType(), is(AccountTransaction.Type.DEPOSIT));
        assertThat(transaction.getDateTime(), is(LocalDateTime.of(2026, 12, 19, 0, 0)));
        assertThat(transaction.getMonetaryAmount(), is(Money.of("BRL", 504154)));
        assertThat(transaction.getNote(), is("contribution"));
        assertThat(created.entity().get("type").getAsString(), is("deposit"));
        assertThat(created.entity().get("date").getAsString(), is("2026-12-19T00:00:00"));
        assertThat(created.entity().getAsJsonObject("amount").get("value").getAsBigDecimal().toPlainString(),
                        is("5041.54"));
    }

    @Test
    public void testCreateSellBooksBothSides()
    {
        var created = TransactionsHandler.createTrade(client, portfolio.getUUID(), json(
                        "{'type':'sell','date':'2026-12-16','instrument':'" + fund.getUUID()
                                        + "','shares':131.84044861,'amount':2915,'fees':1.5,'taxes':2}"));

        var sell = portfolio.getTransactions().get(0);
        assertThat(sell.getType(), is(PortfolioTransaction.Type.SELL));
        assertThat(sell.getShares(), is(Values.Share.factorize(131.84044861)));
        assertThat(sell.getMonetaryAmount(), is(Money.of("BRL", 291500)));
        assertThat(sell.getUnitSum(Transaction.Unit.Type.FEE), is(Money.of("BRL", 150)));
        assertThat(sell.getUnitSum(Transaction.Unit.Type.TAX), is(Money.of("BRL", 200)));

        var cashSide = cash.getTransactions().get(0);
        assertThat(cashSide.getType(), is(AccountTransaction.Type.SELL));
        assertThat(cashSide.getMonetaryAmount(), is(Money.of("BRL", 291500)));

        assertThat(created.entity().getAsJsonObject("cashAccount").get("uuid").getAsString(), is(cash.getUUID()));
        assertThat(created.entity().getAsJsonObject("instrument").get("uuid").getAsString(), is(fund.getUUID()));
    }

    @Test
    public void testListIsOldestFirst()
    {
        TransactionsHandler.createCash(client, cash.getUUID(),
                        json("{'type':'removal','date':'2026-12-16','amount':14.41}"));
        TransactionsHandler.createCash(client, cash.getUUID(),
                        json("{'type':'deposit','date':'2026-12-01','amount':100}"));

        var items = TransactionsHandler.listCash(client, cash.getUUID()).getAsJsonObject().getAsJsonArray("items");
        assertThat(items.get(0).getAsJsonObject().get("type").getAsString(), is("deposit"));
        assertThat(items.get(1).getAsJsonObject().get("type").getAsString(), is("removal"));
    }

    @Test
    public void testEveryViolationIsReportedAndNothingIsRecorded()
    {
        assertRejected(() -> TransactionsHandler.createCash(client, cash.getUUID(),
                        json("{'type':'buy','date':'19/12/2026','amount':-1,'extra':1}")), //
                        "extra unknown-field", "type invalid-value", "date invalid-value", "amount invalid-range");
        assertRejected(() -> TransactionsHandler.createCash(client, cash.getUUID(),
                        json("{'type':'dividends','date':'2026-12-19','amount':1.234}")), //
                        "amount invalid-value", "instrument required");
        assertRejected(() -> TransactionsHandler.createCash(client, cash.getUUID(), json(
                        "{'type':'deposit','date':'2026-12-19','amount':1,'instrument':'" + fund.getUUID() + "'}")),
                        "instrument invalid-value");

        assertThat(cash.getTransactions().size(), is(0));
    }

    @Test
    public void testTradeChecks()
    {
        assertRejected(() -> TransactionsHandler.createTrade(client, portfolio.getUUID(),
                        json("{'type':'deposit','date':'2026-12-19'}")), //
                        "type invalid-value", "instrument required", "shares required", "amount required");
        assertRejected(() -> TransactionsHandler.createTrade(client, portfolio.getUUID(), json("{'type':'buy',"
                        + "'date':'2026-12-19','instrument':'" + foreign.getUUID() + "','shares':1,'amount':10}")),
                        "instrument currency-mismatch");
        assertRejected(() -> TransactionsHandler.createTrade(client, portfolio.getUUID(), json("{'type':'buy',"
                        + "'date':'2026-12-19','instrument':'" + fund.getUUID() + "','shares':1,'amount':1,'fees':2}")),
                        "amount invalid-range");

        assertThat(portfolio.getTransactions().size(), is(0));
        assertThat(cash.getTransactions().size(), is(0));
    }

    @Test
    public void testDeletingOneSideOfASellDeletesBoth()
    {
        TransactionsHandler.createTrade(client, portfolio.getUUID(), json("{'type':'sell','date':'2026-12-16',"
                        + "'instrument':'" + fund.getUUID() + "','shares':1,'amount':10}"));
        TransactionsHandler.createCash(client, cash.getUUID(),
                        json("{'type':'deposit','date':'2026-12-19','amount':5}"));
        var cashSide = cash.getTransactions().stream()
                        .filter(t -> t.getType() == AccountTransaction.Type.SELL).findFirst().orElseThrow();

        assertThat(TransactionsHandler.deleteCash(client, cash.getUUID(), cashSide.getUUID()), is("Cash"));

        assertThat(portfolio.getTransactions().size(), is(0));
        assertThat(cash.getTransactions().size(), is(1));
    }

    @Test
    public void testDeletingAnUnknownTransactionIsNotFound()
    {
        try
        {
            TransactionsHandler.deleteInvestment(client, portfolio.getUUID(), "no-such-transaction");
            Assert.fail("expected not found");
        }
        catch (ApiException e)
        {
            assertThat(e.getStatus(), is(404));
        }
    }
}
