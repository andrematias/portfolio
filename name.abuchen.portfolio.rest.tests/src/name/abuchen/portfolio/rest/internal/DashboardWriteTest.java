package name.abuchen.portfolio.rest.internal;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.is;

import java.util.List;
import java.util.Map;

import org.junit.Assert;
import org.junit.Test;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import name.abuchen.portfolio.model.Client;
import name.abuchen.portfolio.model.Dashboard;
import name.abuchen.portfolio.rest.spi.DashboardCatalog;

@SuppressWarnings("nls")
public class DashboardWriteTest
{
    private static final DashboardCatalog CATALOG = new DashboardCatalog(List.of( //
                    new DashboardCatalog.WidgetType("HEADING", "Heading", "Common", Map.of(), List.of()),
                    new DashboardCatalog.WidgetType("TTWROR", "Return", "Performance", Map.of(), List.of(
                                    setting("DATA_SERIES", "data-series", false),
                                    setting("REPORTING_PERIOD", "reporting-period", false),
                                    setting("FLAG_COLORED_VALUE", "boolean", false))),
                    new DashboardCatalog.WidgetType("TOP", "Top", "Performance", Map.of("LAYOUT", "A"), List.of(
                                    new DashboardCatalog.Setting("LAYOUT", "Layout", "choice", true,
                                                    List.of(new DashboardCatalog.Choice("A", "a"),
                                                                    new DashboardCatalog.Choice("B", "b"))),
                                    new DashboardCatalog.Setting("CLIENT_FILTER", "Filter", "choice", false,
                                                    List.of(new DashboardCatalog.Choice("", "all"),
                                                                    new DashboardCatalog.Choice("x,y", "two"))),
                                    setting("COUNT", "integer", false), setting("DATA_SERIES", "data-series", true),
                                    setting("FUTURE", "not-yet-invented", false)))),
                    List.of(new DashboardCatalog.DataSeries("Client-totals", "Total", "CLIENT", false),
                                    new DashboardCatalog.DataSeries("Derived-1", "Derived", "DERIVED", true)));

    private static DashboardCatalog.Setting setting(String key, String kind, boolean multiple)
    {
        return new DashboardCatalog.Setting(key, key, kind, multiple, List.of());
    }

    private static JsonObject json(String body)
    {
        return JsonParser.parseString(body.replace('\'', '"')).getAsJsonObject();
    }

    @Test
    public void testCreate()
    {
        var client = new Client();

        var created = DashboardsHandler.create(client, CATALOG, json("""
                        {'name':'Overview',
                         'columns':[{'relativeWidth':2,'widgets':[
                            {'type':'HEADING','label':'Key figures'},
                            {'type':'TTWROR','configuration':{'DATA_SERIES':'Client-totals','FLAG_COLORED_VALUE':'false'}},
                            {'type':'TOP','configuration':{'CLIENT_FILTER':'x,y','DATA_SERIES':'Client-totals,Derived-1'}}]},
                          {}]}""")).getAsJsonObject();

        var dashboard = client.getDashboards().findFirst().orElseThrow();
        assertThat(created.get("uuid").getAsString(), is(dashboard.getId()));
        assertThat(dashboard.getName(), is("Overview"));
        assertThat(dashboard.getConfiguration(), is(Map.of()));
        assertThat(dashboard.getColumns().size(), is(2));
        assertThat(dashboard.getColumns().get(0).getWeight(), is(2));
        assertThat(dashboard.getColumns().get(1).getWeight(), is(1));

        var widgets = dashboard.getColumns().get(0).getWidgets();
        assertThat(widgets.stream().map(Dashboard.Widget::getLabel).toList(), contains("Key figures", "Return", "Top"));
        assertThat(widgets.get(1).getConfiguration(),
                        is(Map.of("DATA_SERIES", "Client-totals", "FLAG_COLORED_VALUE", "false")));
        // the default of the type stays unless it is overwritten
        assertThat(widgets.get(2).getConfiguration(), is(Map.of("LAYOUT", "A", "CLIENT_FILTER", "x,y", "DATA_SERIES",
                        "Client-totals,Derived-1")));
    }

    @Test
    public void testEveryViolationIsReportedAndNothingIsCreated()
    {
        var client = new Client();

        try
        {
            DashboardsHandler.create(client, CATALOG, json("""
                            {'name':' ','uuid':'mine','configuration':{'REPORTING_PERIOD':'L1Y0'},
                             'columns':[{'relativeWidth':0,'widgets':[
                                {'type':'NOPE','configuration':{'ANY':'1'}},
                                {'type':'TTWROR','label':7,'configuration':{'HEIGHT':'140','DATA_SERIES':'Derived-1',
                                    'REPORTING_PERIOD':'??','FLAG_COLORED_VALUE':'yes'}},
                                {'type':'TOP','configuration':{'LAYOUT':'A,C','CLIENT_FILTER':'x','COUNT':'3.5',
                                    'DATA_SERIES':'Client-totals,Gone','FUTURE':'1'}},
                                {'configuration':{'COUNT':3}}]}]}"""));
            Assert.fail("expected ApiException");
        }
        catch (ApiException e)
        {
            assertThat(e.getStatus(), is(422));
            assertThat(e.getErrors().stream().map(error -> error.field() + " " + error.code()).toList(), contains( //
                            "uuid unknown-field", //
                            "configuration unknown-field", //
                            "name required", //
                            "columns[0].relativeWidth invalid-range", //
                            "columns[0].widgets[0].type invalid-value", //
                            "columns[0].widgets[1].label invalid-type", //
                            "columns[0].widgets[1].configuration.HEIGHT unknown-field", //
                            "columns[0].widgets[1].configuration.DATA_SERIES invalid-value", //
                            "columns[0].widgets[1].configuration.REPORTING_PERIOD invalid-value", //
                            "columns[0].widgets[1].configuration.FLAG_COLORED_VALUE invalid-value", //
                            "columns[0].widgets[2].configuration.LAYOUT invalid-value", //
                            "columns[0].widgets[2].configuration.CLIENT_FILTER invalid-value", //
                            "columns[0].widgets[2].configuration.COUNT invalid-value", //
                            "columns[0].widgets[2].configuration.DATA_SERIES invalid-value", //
                            "columns[0].widgets[2].configuration.FUTURE invalid-value", //
                            "columns[0].widgets[3].configuration.COUNT invalid-type", //
                            "columns[0].widgets[3].type required"));
            assertThat(client.getDashboards().count(), is(0L));
        }
    }

    @Test
    public void testColumnsAreRequired()
    {
        for (String body : List.of("{'name':'a'}", "{'name':'a','columns':[]}"))
        {
            try
            {
                DashboardsHandler.create(new Client(), CATALOG, json(body));
                Assert.fail("expected ApiException");
            }
            catch (ApiException e)
            {
                assertThat(e.getErrors().get(0).field() + " " + e.getErrors().get(0).code(), is("columns required"));
            }
        }
    }

    @Test
    public void testDelete()
    {
        var client = new Client();
        var dashboard = new Dashboard("dashboard-1");
        dashboard.setName("Overview");
        client.addDashboard(dashboard);

        assertThat(DashboardsHandler.delete(client, "dashboard-1"), is("Overview"));
        assertThat(client.getDashboards().count(), is(0L));

        try
        {
            DashboardsHandler.delete(client, "dashboard-1");
            Assert.fail("expected ApiException");
        }
        catch (ApiException e)
        {
            assertThat(e.getStatus(), is(404));
        }
    }

    @Test
    public void testSeriesMayCarryTheirChartStyle()
    {
        var client = new Client();

        DashboardsHandler.create(client, CATALOG, json("""
                        {'name':'Styled','columns':[{'widgets':[{'type':'TOP','configuration':
                            {'DATA_SERIES':'Client-totals;#000000;SOLID;false;2;true;#000000,Derived-1;#fe84ba;SOLID'}}]}]}"""));

        assertThat(client.getDashboards().count(), is(1L));
    }

    @Test
    public void testUpdateKeepsIdPositionAndWhatIsNotSent()
    {
        var client = new Client();
        DashboardsHandler.create(client, CATALOG, json("{'name':'First','columns':[{'widgets':[]}]}"));
        DashboardsHandler.create(client, CATALOG, json("""
                        {'name':'Second','columns':[{'relativeWidth':3,'widgets':[{'type':'HEADING','label':'A'}]}]}"""));
        var second = client.getDashboards().toList().get(1);

        DashboardsHandler.update(client, CATALOG, second.getId(), json("{'name':'Renamed'}"));

        var renamed = client.getDashboards().toList().get(1);
        assertThat(renamed.getId(), is(second.getId()));
        assertThat(renamed.getName(), is("Renamed"));
        assertThat(renamed.getColumns().get(0).getWeight(), is(3));
        assertThat(renamed.getColumns().get(0).getWidgets().get(0).getLabel(), is("A"));

        DashboardsHandler.update(client, CATALOG, second.getId(),
                        json("{'columns':[{'widgets':[{'type':'HEADING','label':'B'}]},{}]}"));

        var relaid = client.getDashboards().toList().get(1);
        assertThat(relaid.getName(), is("Renamed"));
        assertThat(relaid.getColumns().size(), is(2));
        assertThat(relaid.getColumns().get(0).getWidgets().get(0).getLabel(), is("B"));
        assertThat(client.getDashboards().count(), is(2L));
    }

    @Test
    public void testInvalidUpdateChangesNothing()
    {
        var client = new Client();
        DashboardsHandler.create(client, CATALOG, json("{'name':'First','columns':[{'widgets':[]}]}"));
        var first = client.getDashboards().findFirst().orElseThrow();

        for (var body : List.of("{}", "{'name':' ','columns':[{'widgets':[{'type':'NOPE'}]}]}"))
        {
            try
            {
                DashboardsHandler.update(client, CATALOG, first.getId(), json(body));
                Assert.fail("expected a validation failure for " + body);
            }
            catch (ApiException e)
            {
                assertThat(e.getStatus(), is(422));
            }
        }
        assertThat(client.getDashboards().findFirst().orElseThrow(), is(first));
    }
}
