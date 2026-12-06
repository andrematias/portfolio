package name.abuchen.portfolio.rest.spi;

import java.util.List;
import java.util.Map;

/**
 * What can be put on a dashboard of one file: the kinds of widget with the
 * configuration entries each one reads, and the data series they can show.
 * Supplied by the UI plugin, the only place that knows the widgets.
 */
public record DashboardCatalog(List<WidgetType> widgetTypes, List<DataSeries> dataSeries)
{
    public record WidgetType(String type, String label, String group, Map<String, String> defaultConfiguration,
                    List<Setting> settings)
    {
    }

    /** {@code kind} is one of the values documented for DashboardSetting in openapi.yaml */
    public record Setting(String key, String label, String kind, boolean multiple, List<Choice> choices)
    {
    }

    public record Choice(String value, String label)
    {
    }

    /** a derived series is accepted only by a setting that takes several */
    public record DataSeries(String uuid, String label, String type, boolean derived)
    {
    }
}
