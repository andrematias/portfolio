package name.abuchen.portfolio.snapshot.tax;

import static name.abuchen.portfolio.snapshot.tax.BrazilianIncomeTax.CRYPTO;
import static name.abuchen.portfolio.snapshot.tax.BrazilianIncomeTax.DAY_TRADE;
import static name.abuchen.portfolio.snapshot.tax.BrazilianIncomeTax.DEFAULT_RULES;
import static name.abuchen.portfolio.snapshot.tax.BrazilianIncomeTax.REIT;
import static name.abuchen.portfolio.snapshot.tax.BrazilianIncomeTax.STOCKS;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.comparesEqualTo;
import static org.hamcrest.Matchers.is;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.Test;

import name.abuchen.portfolio.junit.PortfolioBuilder;
import name.abuchen.portfolio.junit.SecurityBuilder;
import name.abuchen.portfolio.junit.TaxonomyBuilder;
import name.abuchen.portfolio.junit.TestCurrencyConverter;
import name.abuchen.portfolio.model.Client;
import name.abuchen.portfolio.model.Portfolio;
import name.abuchen.portfolio.model.PortfolioTransferEntry;
import name.abuchen.portfolio.model.Security;
import name.abuchen.portfolio.model.Taxonomy;
import name.abuchen.portfolio.model.TaxonomyTemplate;
import name.abuchen.portfolio.snapshot.tax.BrazilianIncomeTax.Assessment;
import name.abuchen.portfolio.snapshot.tax.BrazilianIncomeTax.Darf;
import name.abuchen.portfolio.snapshot.tax.BrazilianIncomeTax.Result;
import name.abuchen.portfolio.snapshot.tax.BrazilianIncomeTax.Sale;
import name.abuchen.portfolio.snapshot.tax.BrazilianIncomeTax.Trade;

@SuppressWarnings("nls")
public class BrazilianIncomeTaxTest
{
    private final Map<String, Security> securities = new HashMap<>();

    private Trade trade(Trade.Kind kind, String day, String security, String group, String qty, String gross,
                    String charges)
    {
        Security s = securities.computeIfAbsent(security, n -> new Security(n, "BRL"));
        return new Trade(LocalDate.parse(day).atStartOfDay(), s, group, kind, new BigDecimal(qty),
                        new BigDecimal(gross), new BigDecimal(charges));
    }

    private Trade buy(String day, String security, String group, String qty, String gross)
    {
        return trade(Trade.Kind.BUY, day, security, group, qty, gross, "0");
    }

    private Trade sell(String day, String security, String group, String qty, String gross)
    {
        return trade(Trade.Kind.SELL, day, security, group, qty, gross, "0");
    }

    private static List<Sale> book(Trade... trades)
    {
        return BrazilianIncomeTax.sales(List.of(trades));
    }

    private static Assessment assess(Trade... trades)
    {
        return BrazilianIncomeTax.assess(book(trades), DEFAULT_RULES);
    }

    private static Result result(Assessment a, String month, String group)
    {
        return a.results().stream().filter(r -> r.month().equals(YearMonth.parse(month)) && r.group().equals(group))
                        .findFirst().orElseThrow(() -> new AssertionError(month + " " + group + " " + a.results()));
    }

    private static Darf darf(Assessment a, String month, String label)
    {
        return a.darfs().stream().filter(d -> d.month().equals(YearMonth.parse(month)) && d.label().equals(label))
                        .findFirst().orElseThrow(() -> new AssertionError(month + " " + label + " " + a.darfs()));
    }

    private static void eq(BigDecimal actual, String expected)
    {
        assertThat(actual.setScale(6, RoundingMode.HALF_UP), comparesEqualTo(new BigDecimal(expected)));
    }

    @Test
    public void testBookUsesOneAverageCostAcrossTrades()
    {
        var sales = book(buy("2024-01-02", "X", CRYPTO, "1", "100"),
                        trade(Trade.Kind.BUY, "2024-01-03", "X", CRYPTO, "1", "200", "10"),
                        sell("2024-01-04", "X", CRYPTO, "1", "300"), sell("2024-01-05", "X", CRYPTO, "1", "100"));
        assertThat(sales.size(), is(2));
        eq(sales.get(0).basis(), "155");
        eq(sales.get(0).gain(), "145");
        eq(sales.get(1).basis(), "155");
    }

    @Test
    public void testRemovalLowersThePositionWithoutASale()
    {
        var sales = book(buy("2024-01-02", "X", CRYPTO, "2", "200"),
                        trade(Trade.Kind.REMOVE, "2024-01-03", "X", CRYPTO, "1", "0", "0"),
                        sell("2024-01-04", "X", CRYPTO, "1", "300"));
        assertThat(sales.size(), is(1));
        eq(sales.get(0).basis(), "100");
    }

    @Test
    public void testSameDayStockTradesAreDayTrade()
    {
        var sales = book(buy("2024-01-02", "S", STOCKS, "100", "1000"), buy("2024-01-03", "S", STOCKS, "50", "600"),
                        sell("2024-01-03", "S", STOCKS, "80", "1040"), sell("2024-01-04", "S", STOCKS, "70", "700"));
        Sale s = sales.get(0);
        eq(s.dayTradeQty(), "50");
        eq(s.dayTradeGross(), "650");
        eq(s.dayTradeGain(), "50");
        eq(s.commonGain(), "90");
        eq(sales.get(1).basis(), "700");
    }

    @Test
    public void testLeftoverDayPurchaseEntersTheAverageCost()
    {
        var sales = book(buy("2024-01-03", "S", STOCKS, "100", "1200"), sell("2024-01-03", "S", STOCKS, "40", "520"),
                        sell("2024-01-04", "S", STOCKS, "60", "600"));
        eq(sales.get(0).dayTradeGain(), "40");
        eq(sales.get(0).commonQty(), "0");
        eq(sales.get(1).basis(), "720");
    }

    @Test
    public void testOtherGroupsHaveNoDayTrade()
    {
        var sales = book(buy("2024-01-03", "C", CRYPTO, "1", "100"), sell("2024-01-03", "C", CRYPTO, "1", "150"));
        eq(sales.get(0).dayTradeQty(), "0");
        eq(sales.get(0).gain(), "50");
    }

    @Test
    public void testCryptoExemptionAndRate()
    {
        var a = assess(buy("2021-03-01", "C", CRYPTO, "2", "20000"), sell("2021-03-02", "C", CRYPTO, "1", "10500"),
                        buy("2021-04-01", "C", CRYPTO, "4", "40000"), sell("2021-04-02", "C", CRYPTO, "4", "41000"));
        var mar = result(a, "2021-03", CRYPTO);
        assertThat(mar.exceeded(), is(false));
        eq(mar.estimatedTax(), "0");
        var apr = result(a, "2021-04", CRYPTO);
        assertThat(apr.exceeded(), is(true));
        eq(apr.estimatedTax(), "150");
        eq(apr.lossBalance(), "0");
    }

    @Test
    public void testCryptoLossIsNotCarried()
    {
        var a = assess(buy("2021-03-01", "C", CRYPTO, "10", "50000"), sell("2021-03-02", "C", CRYPTO, "5", "20000"),
                        sell("2021-04-02", "C", CRYPTO, "5", "40000"));
        var r = result(a, "2021-04", CRYPTO);
        eq(r.lossUsed(), "0");
        eq(r.estimatedTax(), "2250");
    }

    @Test
    public void testStockLossCarriesAcrossExemptMonths()
    {
        var a = assess(buy("2024-01-02", "S", STOCKS, "300", "30000"), sell("2024-01-10", "S", STOCKS, "100", "8000"),
                        sell("2024-02-10", "S", STOCKS, "100", "11000"),
                        sell("2024-03-10", "S", STOCKS, "100", "25000"));
        eq(result(a, "2024-01", STOCKS).lossBalance(), "2000");
        var feb = result(a, "2024-02", STOCKS);
        assertThat(feb.exceeded(), is(false));
        eq(feb.lossUsed(), "0");
        eq(feb.lossBalance(), "2000");
        var mar = result(a, "2024-03", STOCKS);
        eq(mar.lossUsed(), "2000");
        eq(mar.taxable(), "13000");
        eq(mar.estimatedTax(), "1950");
    }

    @Test
    public void testLossesStayWithinTheirGroup()
    {
        var a = assess(buy("2024-01-02", "F", REIT, "100", "10000"), sell("2024-01-10", "F", REIT, "100", "9000"),
                        buy("2024-02-02", "S", STOCKS, "100", "20000"),
                        sell("2024-02-10", "S", STOCKS, "100", "25000"), buy("2024-03-02", "F", REIT, "100", "10000"),
                        sell("2024-03-10", "F", REIT, "100", "11500"));
        var feb = result(a, "2024-02", STOCKS);
        eq(feb.lossUsed(), "0");
        eq(feb.estimatedTax(), "750");
        var mar = result(a, "2024-03", REIT);
        assertThat(mar.exceeded(), is(true));
        eq(mar.lossUsed(), "1000");
        eq(mar.estimatedTax(), "100");
    }

    @Test
    public void testDayTradeIsTaxedWithoutExemption()
    {
        var a = assess(buy("2024-05-06", "S", STOCKS, "100", "1000"), sell("2024-05-06", "S", STOCKS, "100", "1500"));
        var r = result(a, "2024-05", DAY_TRADE);
        assertThat(r.exceeded(), is(true));
        assertThat(r.count(), is(1));
        eq(r.estimatedTax(), "100");
        assertThat(a.results().stream().anyMatch(x -> x.group().equals(STOCKS)), is(false));
        var d = darf(a, "2024-05", "bolsa");
        eq(d.withheld(), "5");
        eq(d.deducted(), "5");
        eq(d.payable(), "95");
        assertThat(d.code(), is(BrazilianIncomeTax.DARF_EXCHANGE));
        assertThat(d.dueDate(), is(LocalDate.parse("2024-06-28")));
    }

    @Test
    public void testDayTradeSalesStayOutOfTheExemption()
    {
        var a = assess(buy("2024-05-02", "S", STOCKS, "100", "10000"), buy("2024-05-06", "S", STOCKS, "200", "20000"),
                        sell("2024-05-06", "S", STOCKS, "300", "33000"));
        var common = result(a, "2024-05", STOCKS);
        eq(common.sales(), "11000");
        assertThat(common.exceeded(), is(false));
    }

    @Test
    public void testCommonWithholdingAndCredit()
    {
        var a = assess(buy("2024-01-02", "S", STOCKS, "1000", "100000"),
                        sell("2024-01-10", "S", STOCKS, "500", "50000"),
                        sell("2024-02-10", "S", STOCKS, "500", "57000"));
        var jan = darf(a, "2024-01", "bolsa");
        eq(jan.withheld(), "2.5");
        eq(jan.payable(), "0");
        var feb = darf(a, "2024-02", "bolsa");
        eq(feb.tax(), "1050");
        eq(feb.deducted(), "5.35");
        eq(feb.payable(), "1044.65");
    }

    @Test
    public void testSmallWithholdingIsWaived()
    {
        var a = assess(buy("2024-01-02", "S", STOCKS, "100", "10000"), sell("2024-01-10", "S", STOCKS, "100", "15000"));
        assertThat(a.darfs().isEmpty(), is(true));
    }

    @Test
    public void testDarfBelowMinimumIsCarried()
    {
        var a = assess(buy("2024-01-02", "F", REIT, "100", "1000"), sell("2024-01-10", "F", REIT, "10", "140"),
                        sell("2024-02-10", "F", REIT, "10", "140"));
        var jan = darf(a, "2024-01", "bolsa");
        eq(jan.tax(), "8");
        eq(jan.payable(), "0");
        var feb = darf(a, "2024-02", "bolsa");
        eq(feb.carried(), "8");
        eq(feb.payable(), "16");
    }

    @Test
    public void testGroupWithoutRule()
    {
        var a = assess(buy("2024-01-02", "E", "etf_exterior", "1", "100"),
                        sell("2024-01-10", "E", "etf_exterior", "1", "99999"));
        var r = result(a, "2024-01", "etf_exterior");
        assertThat(r.hasRule(), is(false));
        assertThat(r.exceeded(), is(false));
        assertThat(a.darfs().isEmpty(), is(true));
    }

    @Test
    public void testResultsAreNewestFirst()
    {
        var a = assess(buy("2024-01-02", "C", CRYPTO, "2", "200"), sell("2024-01-10", "C", CRYPTO, "1", "100"),
                        sell("2024-03-10", "C", CRYPTO, "1", "100"));
        assertThat(a.results().get(0).month(), is(YearMonth.parse("2024-03")));
        assertThat(a.results().get(1).month(), is(YearMonth.parse("2024-01")));
    }

    @Test
    public void testDueDate()
    {
        assertThat(BrazilianIncomeTax.dueDate(YearMonth.parse("2021-03")), is(LocalDate.parse("2021-04-30")));
        assertThat(BrazilianIncomeTax.dueDate(YearMonth.parse("2021-06")), is(LocalDate.parse("2021-07-30")));
        assertThat(BrazilianIncomeTax.dueDate(YearMonth.parse("2021-12")), is(LocalDate.parse("2022-01-31")));
        assertThat(BrazilianIncomeTax.dueDate(YearMonth.parse("2022-03")), is(LocalDate.parse("2022-04-29")));
    }

    @Test
    public void testTemplateBuildsTheTaxTaxonomy()
    {
        Client client = new Client();
        client.addTaxonomy(TaxonomyTemplate.byId(BrazilianIncomeTax.TAXONOMY_KEY).build());
        Taxonomy taxonomy = BrazilianIncomeTax.findTaxonomy(client).orElseThrow();
        assertThat(taxonomy.getRoot().getChildren().stream().map(c -> c.getKey()).toList(),
                        is(List.of(STOCKS, REIT, CRYPTO, "renda_fixa", "etf_exterior")));
    }

    @Test
    public void testTradesComeFromTheClientWithTheTaxonomyGroup()
    {
        Client client = new Client();
        Taxonomy taxonomy = new TaxonomyBuilder().addClassification("stocks").addTo(client);
        taxonomy.getRoot().setKey(BrazilianIncomeTax.TAXONOMY_KEY);
        taxonomy.getClassificationById("stocks").setKey(STOCKS);

        Security stock = new SecurityBuilder().assign(taxonomy, "stocks").addTo(client);
        Security other = new SecurityBuilder().addTo(client);

        new PortfolioBuilder() //
                        .buy(stock, "2024-01-02", PortfolioBuilder.sharesOf(100), PortfolioBuilder.amountOf(1010),
                                        PortfolioBuilder.amountOf(10), 0)
                        .sell(stock, "2024-02-02", PortfolioBuilder.sharesOf(100), PortfolioBuilder.amountOf(1495),
                                        PortfolioBuilder.amountOf(5))
                        .outbound_delivery(other, "2024-03-02", PortfolioBuilder.sharesOf(1),
                                        PortfolioBuilder.amountOf(50), 0, 0)
                        .addTo(client);

        List<Trade> trades = new ArrayList<>(BrazilianIncomeTax.trades(client, taxonomy, p -> true, new TestCurrencyConverter()));
        assertThat(trades.size(), is(2));
        assertThat(trades.get(0).group(), is(STOCKS));
        eq(trades.get(0).gross(), "1000");
        eq(trades.get(0).charges(), "10");
        assertThat(trades.stream().anyMatch(t -> t.security() == other), is(false));

        var sales = BrazilianIncomeTax.sales(trades);
        eq(sales.get(0).basis(), "1010");
        eq(sales.get(0).gain(), "485");
    }

    @Test
    public void testFilteredPortfolioKeepsTheTransferredCost()
    {
        Client client = new Client();
        Taxonomy taxonomy = new TaxonomyBuilder().addClassification("crypto").addTo(client);
        taxonomy.getRoot().setKey(BrazilianIncomeTax.TAXONOMY_KEY);
        taxonomy.getClassificationById("crypto").setKey(CRYPTO);
        Security btc = new SecurityBuilder().assign(taxonomy, "crypto").addTo(client);

        Portfolio other = new PortfolioBuilder()
                        .buy(btc, "2024-01-02", PortfolioBuilder.sharesOf(2), PortfolioBuilder.amountOf(200))
                        .addTo(client);
        Portfolio declared = new PortfolioBuilder()
                        .sell(btc, "2024-01-04", PortfolioBuilder.sharesOf(1), PortfolioBuilder.amountOf(300))
                        .addTo(client);

        PortfolioTransferEntry transfer = new PortfolioTransferEntry(other, declared);
        transfer.setDate(LocalDate.parse("2024-01-03").atStartOfDay());
        transfer.setSecurity(btc);
        transfer.setShares(PortfolioBuilder.sharesOf(1));
        transfer.setAmount(PortfolioBuilder.amountOf(100));
        transfer.setCurrencyCode(btc.getCurrencyCode());
        transfer.insert();

        var sales = BrazilianIncomeTax.sales(
                        BrazilianIncomeTax.trades(client, taxonomy, declared::equals, new TestCurrencyConverter()));
        assertThat(sales.size(), is(1));
        eq(sales.get(0).basis(), "100");
        eq(sales.get(0).gain(), "200");

        var all = BrazilianIncomeTax.sales(
                        BrazilianIncomeTax.trades(client, taxonomy, p -> true, new TestCurrencyConverter()));
        eq(all.get(0).basis(), "100");
    }
}
