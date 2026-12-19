package name.abuchen.portfolio.ui.views;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.closeTo;
import static org.hamcrest.Matchers.is;

import java.time.LocalDate;

import org.junit.Test;

import name.abuchen.portfolio.junit.TestCurrencyConverter;
import name.abuchen.portfolio.model.LatestSecurityPrice;
import name.abuchen.portfolio.model.Security;
import name.abuchen.portfolio.model.SecurityPrice;
import name.abuchen.portfolio.money.CurrencyUnit;
import name.abuchen.portfolio.money.Values;

@SuppressWarnings("nls")
public class SecuritiesChartCurrencyTest
{
    @Test
    public void testEachPriceIsConvertedAtTheRateOfItsDay()
    {
        Security security = new Security("Fund", CurrencyUnit.USD);
        security.addPrice(new SecurityPrice(LocalDate.parse("2015-01-02"), Values.Quote.factorize(120.43)));
        security.addPrice(new SecurityPrice(LocalDate.parse("2015-01-05"), Values.Quote.factorize(119.15)));
        security.setLatest(new LatestSecurityPrice(LocalDate.parse("2015-01-05"), Values.Quote.factorize(119.15)));

        Security converted = SecuritiesChart.inCurrency(security, new TestCurrencyConverter().with(CurrencyUnit.EUR));

        assertThat(converted.getCurrencyCode(), is(CurrencyUnit.EUR));
        assertThat(converted.getPrices().get(0).getValue() / Values.Quote.divider(), closeTo(100, 0.00001));
        assertThat(converted.getPrices().get(1).getValue() / Values.Quote.divider(), closeTo(100, 0.00001));
        assertThat(converted.getLatest().getValue() / Values.Quote.divider(), closeTo(100, 0.00001));
        assertThat(security.getPrices().get(0).getValue(), is(Values.Quote.factorize(120.43)));
    }
}
