package name.abuchen.portfolio.ui.addons;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasItems;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;

import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import org.eclipse.jface.preference.PreferenceStore;
import org.junit.Test;

import name.abuchen.portfolio.model.Classification;
import name.abuchen.portfolio.model.Client;
import name.abuchen.portfolio.model.Dashboard;
import name.abuchen.portfolio.model.Taxonomy;
import name.abuchen.portfolio.money.ExchangeRateProviderFactory;
import name.abuchen.portfolio.rest.spi.DashboardCatalog;
import name.abuchen.portfolio.ui.views.dashboard.WidgetFactory;

@SuppressWarnings("nls")
public class DashboardCatalogBuilderTest
{
    private static final Set<String> KINDS = Set.of("choice", "boolean", "integer", "amount", "rate", "text",
                    "data-series", "reporting-period");

    private static DashboardCatalog build(Client client)
    {
        return DashboardCatalogBuilder.build(client, new PreferenceStore(), new ExchangeRateProviderFactory(client));
    }

    /** every kind of widget can be described without a control, also in an empty file */
    @Test
    public void testEveryWidgetTypeIsDescribed()
    {
        var catalog = build(new Client());

        assertThat(catalog.widgetTypes().stream().map(DashboardCatalog.WidgetType::type).toList(),
                        is(Arrays.stream(WidgetFactory.values()).map(WidgetFactory::name).toList()));

        var configKeys = Arrays.stream(Dashboard.Config.values()).map(Dashboard.Config::name).toList();
        var undeclared = new TreeSet<String>();
        for (DashboardCatalog.WidgetType type : catalog.widgetTypes())
        {
            var keys = type.settings().stream().map(DashboardCatalog.Setting::key).toList();
            for (DashboardCatalog.Setting setting : type.settings())
            {
                assertThat(type.type() + "." + setting.key(), configKeys, hasItem(setting.key()));
                assertThat(type.type() + "." + setting.key(), KINDS, hasItem(setting.kind()));
            }

            // what the application sets by default must be something the widget declares
            for (String key : type.defaultConfiguration().keySet())
            {
                if (!keys.contains(key))
                    undeclared.add(type.type() + "." + key);
            }
        }
        assertThat("default entries no setting declares: " + undeclared, undeclared, is(empty()));
    }

    @Test
    public void testSettingsOfAnIndicatorAndAChart()
    {
        var catalog = build(new Client());

        assertThat(keys(catalog, "TTWROR"), hasItems("DATA_SERIES", "REPORTING_PERIOD"));
        assertThat(keys(catalog, "HEADING"), is(empty()));

        var capitalGains = setting(catalog, "PERFORMANCE_TOP_CONTRIBUTORS", "EARNING_TYPE");
        assertThat(capitalGains.multiple(), is(true));
        assertThat(capitalGains.choices().stream().map(DashboardCatalog.Choice::value).toList(),
                        is(List.of("UNREALIZED", "REALIZED")));
        assertThat(keys(catalog, "CHART"), hasItems("CONFIG_UUID", "AGGREGATION", "HEIGHT", "SHOW_Y_AXIS"));

        var aggregation = setting(catalog, "CHART", "AGGREGATION");
        assertThat(aggregation.kind(), is("choice"));
        assertThat(aggregation.multiple(), is(false));
        assertThat(aggregation.choices(), is(not(empty())));

        assertThat(catalog.dataSeries().stream().map(DashboardCatalog.DataSeries::uuid).toList(),
                        hasItem("Client-totals"));
    }

    /** choices are those of the file */
    @Test
    public void testChoicesNameTheTaxonomiesOfTheFile()
    {
        var client = new Client();
        var taxonomy = new Taxonomy("Asset classes");
        taxonomy.setRootNode(new Classification("root", "Asset classes"));
        client.addTaxonomy(taxonomy);

        var choices = setting(build(client), "TAXONOMY_CHART", "TAXONOMY").choices();

        assertThat(choices, is(List.of(new DashboardCatalog.Choice(taxonomy.getId(), "Asset classes"))));
    }

    private static List<String> keys(DashboardCatalog catalog, String type)
    {
        return type(catalog, type).settings().stream().map(DashboardCatalog.Setting::key).toList();
    }

    private static DashboardCatalog.Setting setting(DashboardCatalog catalog, String type, String key)
    {
        return type(catalog, type).settings().stream().filter(s -> s.key().equals(key)).findFirst().orElseThrow();
    }

    private static DashboardCatalog.WidgetType type(DashboardCatalog catalog, String type)
    {
        return catalog.widgetTypes().stream().filter(t -> t.type().equals(type)).findFirst().orElseThrow();
    }
}
