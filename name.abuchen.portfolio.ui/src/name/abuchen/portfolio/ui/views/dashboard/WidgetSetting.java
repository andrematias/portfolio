package name.abuchen.portfolio.ui.views.dashboard;

import java.util.List;

import name.abuchen.portfolio.model.Dashboard;

/**
 * One entry a widget keeps in its configuration, described for a caller that
 * cannot open the widget's menu.
 */
public record WidgetSetting(Dashboard.Config key, String label, Kind kind, boolean multiple, List<Choice> choices)
{
    public enum Kind
    {
        /** one of the choices; several joined by a comma if multiple */
        CHOICE,
        BOOLEAN,
        INTEGER,
        /** in hundredths of the file's base currency */
        AMOUNT,
        /** a fraction: 0.05 is 5% */
        RATE,
        TEXT,
        /** the UUID of a data series; several joined by a comma if multiple */
        DATA_SERIES,
        /** a code as written by ReportingPeriod#getCode */
        REPORTING_PERIOD
    }

    public record Choice(String value, String label)
    {
    }

    public static WidgetSetting of(Dashboard.Config key, String label, Kind kind)
    {
        return new WidgetSetting(key, label, kind, false, List.of());
    }

    public static WidgetSetting choice(Dashboard.Config key, String label, boolean multiple, List<Choice> choices)
    {
        return new WidgetSetting(key, label, Kind.CHOICE, multiple, choices);
    }
}
