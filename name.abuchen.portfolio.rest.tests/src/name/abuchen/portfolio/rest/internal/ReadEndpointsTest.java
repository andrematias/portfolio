package name.abuchen.portfolio.rest.internal;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;

import java.util.List;
import java.util.Map;

import org.junit.Assert;
import org.junit.Test;

import com.google.gson.JsonParser;

import name.abuchen.portfolio.junit.AccountBuilder;
import name.abuchen.portfolio.junit.PortfolioBuilder;
import name.abuchen.portfolio.junit.SecurityBuilder;
import name.abuchen.portfolio.model.Client;
import name.abuchen.portfolio.model.Dashboard;
import name.abuchen.portfolio.rest.spi.DashboardCatalog;

@SuppressWarnings("nls")
public class ReadEndpointsTest
{
    @Test
    public void testSecuritiesListAndGet()
    {
        var client = new Client();
        var security = new SecurityBuilder().addTo(client);
        security.setName("ACME");
        security.setIsin("DE0001234567");

        var list = SecuritiesHandler.list(client).getAsJsonObject();
        assertThat(list.get("items").getAsJsonArray().size(), is(1));

        var single = SecuritiesHandler.get(client, security.getUUID()).getAsJsonObject();
        assertThat(single.get("name").getAsString(), is("ACME"));
        assertThat(single.get("isin").getAsString(), is("DE0001234567"));
        assertThat(single.get("uuid").getAsString(), is(security.getUUID()));
    }

    /**
     * The retired flag is not part of the API until the naming ("retired" in the
     * model, "deactivated" in the UI) is settled.
     */
    @Test
    public void testRetiredFlagIsNotExposed()
    {
        var client = new Client();
        var security = new SecurityBuilder().addTo(client);
        security.setRetired(true);

        var single = SecuritiesHandler.get(client, security.getUUID()).getAsJsonObject();
        assertThat(single.has("isRetired"), is(false));

        try
        {
            SecuritiesHandler.patch(client, security.getUUID(), JsonParser.parseString("{\"isRetired\":false}") //
                            .getAsJsonObject());
            Assert.fail("expected ApiException");
        }
        catch (ApiException e)
        {
            assertThat(e.getStatus(), is(422));
            assertThat(e.getErrors().get(0).code(), is("unknown-field"));
            assertThat(security.isRetired(), is(true)); // nothing applied
        }
    }

    @Test
    public void testUnknownSecurityUuidIs404()
    {
        try
        {
            SecuritiesHandler.get(new Client(), "no-such-uuid");
            Assert.fail("expected ApiException");
        }
        catch (ApiException e)
        {
            assertThat(e.getStatus(), is(404));
        }
    }

    @Test
    public void testAccountsAndPortfolios()
    {
        var client = new Client();
        var account = new AccountBuilder().addTo(client);
        new PortfolioBuilder(account).addTo(client);

        assertThat(AccountsHandler.list(client).getAsJsonObject().get("items").getAsJsonArray().size(), is(1));

        var portfolios = PortfoliosHandler.list(client).getAsJsonObject().get("items").getAsJsonArray();
        assertThat(portfolios.size(), is(1));
        assertThat(portfolios.get(0).getAsJsonObject().get("referenceCashAccount").getAsString(),
                        is(account.getUUID()));
    }

    @Test
    public void testDashboardsListAndGet()
    {
        var widget = new Dashboard.Widget();
        widget.setType("HEADING");
        widget.setLabel("Key figures");
        widget.getConfiguration().put("HEIGHT", "140");
        widget.getConfiguration().put("DATA_SERIES", "Client-totals");

        var unlabeled = new Dashboard.Widget();
        unlabeled.setType("TTWROR");

        var column = new Dashboard.Column();
        column.setWeight(2);
        column.getWidgets().add(widget);
        column.getWidgets().add(unlabeled);

        var dashboard = new Dashboard("dashboard-1");
        dashboard.setName("Overview");
        dashboard.getConfiguration().put("REPORTING_PERIOD", "L1Y0");
        dashboard.getColumns().add(column);

        var client = new Client();
        client.addDashboard(dashboard);

        var items = DashboardsHandler.list(client).getAsJsonObject().get("items").getAsJsonArray();
        assertThat(items.toString(), is("[{\"uuid\":\"dashboard-1\",\"name\":\"Overview\"}]"));

        // configuration keys come out sorted; a missing label is omitted
        assertThat(DashboardsHandler.get(client, "dashboard-1").toString(),
                        is("{\"uuid\":\"dashboard-1\",\"name\":\"Overview\","
                                        + "\"configuration\":{\"REPORTING_PERIOD\":\"L1Y0\"},"
                                        + "\"columns\":[{\"relativeWidth\":2,\"widgets\":["
                                        + "{\"type\":\"HEADING\",\"label\":\"Key figures\","
                                        + "\"configuration\":{\"DATA_SERIES\":\"Client-totals\",\"HEIGHT\":\"140\"}},"
                                        + "{\"type\":\"TTWROR\",\"configuration\":{}}]}]}"));
    }

    @Test
    public void testUnknownDashboardUuidIs404()
    {
        try
        {
            DashboardsHandler.get(new Client(), "no-such-uuid");
            Assert.fail("expected ApiException");
        }
        catch (ApiException e)
        {
            assertThat(e.getStatus(), is(404));
        }
    }

    @Test
    public void testDashboardWidgetTypes()
    {
        var choice = new DashboardCatalog.Setting("LAYOUT", "Layout", "choice", true,
                        List.of(new DashboardCatalog.Choice("FULL", "Full")));
        var series = new DashboardCatalog.Setting("DATA_SERIES", "Data series", "data-series", false, List.of());
        var catalog = new DashboardCatalog(
                        List.of(new DashboardCatalog.WidgetType("CALCULATION", "Calculation", "Performance",
                                        Map.of("LAYOUT", "FULL"), List.of(choice, series))),
                        List.of(new DashboardCatalog.DataSeries("Client-totals", "Total", "CLIENT", false)));

        // only a choice carries choices
        assertThat(DashboardsHandler.widgetTypes(catalog).toString(),
                        is("{\"items\":[{\"type\":\"CALCULATION\",\"label\":\"Calculation\","
                                        + "\"group\":\"Performance\",\"defaultConfiguration\":{\"LAYOUT\":\"FULL\"},"
                                        + "\"settings\":[{\"key\":\"LAYOUT\",\"label\":\"Layout\",\"kind\":\"choice\","
                                        + "\"multiple\":true,\"choices\":[{\"value\":\"FULL\",\"label\":\"Full\"}]},"
                                        + "{\"key\":\"DATA_SERIES\",\"label\":\"Data series\",\"kind\":\"data-series\","
                                        + "\"multiple\":false}]}],"
                                        + "\"dataSeries\":[{\"uuid\":\"Client-totals\",\"label\":\"Total\","
                                        + "\"type\":\"CLIENT\",\"derived\":false}]}"));
    }
}
