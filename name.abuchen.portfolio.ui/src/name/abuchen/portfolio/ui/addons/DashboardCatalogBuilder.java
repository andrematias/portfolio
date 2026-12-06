package name.abuchen.portfolio.ui.addons;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.TreeMap;

import org.eclipse.jface.preference.IPreferenceStore;

import name.abuchen.portfolio.model.Client;
import name.abuchen.portfolio.model.Dashboard;
import name.abuchen.portfolio.money.ExchangeRateProviderFactory;
import name.abuchen.portfolio.rest.spi.DashboardCatalog;
import name.abuchen.portfolio.ui.views.dashboard.DashboardData;
import name.abuchen.portfolio.ui.views.dashboard.WidgetFactory;
import name.abuchen.portfolio.ui.views.dashboard.WidgetSetting;
import name.abuchen.portfolio.ui.views.dataseries.DataSeries;
import name.abuchen.portfolio.ui.views.dataseries.DataSeriesCache;

/**
 * Describes every kind of widget by constructing it once without a control and
 * asking its configuration what it stores, so the description cannot drift
 * from the widgets.
 */
public final class DashboardCatalogBuilder
{
    private DashboardCatalogBuilder()
    {
    }

    public static DashboardCatalog build(Client client, IPreferenceStore preferences,
                    ExchangeRateProviderFactory factory)
    {
        var data = new DashboardData(client, preferences, null, factory, new DataSeriesCache(client, factory));

        // the heat maps size themselves by the number of columns
        var dashboard = new Dashboard("catalog"); //$NON-NLS-1$
        dashboard.getColumns().add(new Dashboard.Column());
        data.setDashboard(dashboard);

        var types = new ArrayList<DashboardCatalog.WidgetType>();
        for (WidgetFactory type : WidgetFactory.values())
        {
            var widget = type.constructWidget();
            var defaults = new TreeMap<>(widget.getConfiguration());

            var settings = type.constructDelegate(widget, data).getWidgetConfigs()
                            .flatMap(config -> config.getSettings().stream()).map(DashboardCatalogBuilder::convert)
                            .toList();

            types.add(new DashboardCatalog.WidgetType(type.name(), type.getLabel(), type.getGroup(), defaults,
                            settings));
        }

        var series = new ArrayList<DashboardCatalog.DataSeries>();
        data.getDataSeriesSet().getAvailableSeries().forEach(s -> series.add(convert(s, false)));
        data.getDataSeriesSet().getAvailableDerivedSeries().forEach(s -> series.add(convert(s, true)));

        return new DashboardCatalog(types, series);
    }

    private static DashboardCatalog.Setting convert(WidgetSetting setting)
    {
        List<DashboardCatalog.Choice> choices = setting.choices().stream()
                        .map(choice -> new DashboardCatalog.Choice(choice.value(), choice.label())).toList();

        return new DashboardCatalog.Setting(setting.key().name(), setting.label(),
                        setting.kind().name().toLowerCase(Locale.ROOT).replace('_', '-'), setting.multiple(),
                        choices);
    }

    private static DashboardCatalog.DataSeries convert(DataSeries series, boolean derived)
    {
        return new DashboardCatalog.DataSeries(series.getUUID(), series.getDialogLabel(), series.getType().name(),
                        derived);
    }
}
