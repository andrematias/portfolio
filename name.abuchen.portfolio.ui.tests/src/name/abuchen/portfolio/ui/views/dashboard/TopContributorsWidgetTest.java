package name.abuchen.portfolio.ui.views.dashboard;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;

import java.util.List;

import org.junit.Test;

import name.abuchen.portfolio.model.Security;
import name.abuchen.portfolio.money.CurrencyUnit;
import name.abuchen.portfolio.money.Money;
import name.abuchen.portfolio.money.Values;
import name.abuchen.portfolio.ui.views.dashboard.TopContributorsWidget.ContributorRecord;

@SuppressWarnings("nls")
public class TopContributorsWidgetTest
{
    private static ContributorRecord of(Security security, double amount)
    {
        return new ContributorRecord(security.getName(), security, "category", false,
                        Money.of(CurrencyUnit.EUR, Values.Amount.factorize(amount)), amount > 0);
    }

    @Test
    public void testUnrealizedAndRealizedGainsOfOneSecurityAreOneRow()
    {
        var held = new Security("held", CurrencyUnit.EUR);
        var other = new Security("other", CurrencyUnit.EUR);
        var flat = new Security("flat", CurrencyUnit.EUR);

        var merged = TopContributorsWidget.mergeBySecurity(List.of(of(held, 100), of(other, 5), of(flat, 20), // unrealized
                        of(held, -250), of(flat, -20))); // realized

        assertThat(merged.stream().map(r -> r.label() + " " + r.value().getAmount() + " " + r.isPositiveContribution())
                        .toList(), contains("held -15000 false", "other 500 true"));
    }
}
