package name.abuchen.portfolio.rest.internal;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import name.abuchen.portfolio.model.Client;
import name.abuchen.portfolio.model.Dashboard;
import name.abuchen.portfolio.rest.internal.ApiException.FieldError;
import name.abuchen.portfolio.rest.spi.DashboardCatalog;
import name.abuchen.portfolio.snapshot.ReportingPeriod;

/**
 * Creates a dashboard from a request body. Everything is checked against the
 * catalog of the file before anything is built, because a widget the
 * application cannot construct, or an entry it cannot parse, is silently
 * replaced by a default when the dashboard is shown.
 */
@SuppressWarnings("nls")
/* package */ final class DashboardWriter
{
    /**
     * Without the dashboard's own configuration: the application writes a
     * reporting period there but never reads it, so accepting one would promise
     * a default that does not exist.
     */
    private static final Set<String> DASHBOARD_FIELDS = Set.of("name", "columns");
    private static final Set<String> COLUMN_FIELDS = Set.of("relativeWidth", "widgets");
    private static final Set<String> WIDGET_FIELDS = Set.of("type", "label", "configuration");

    private final Map<String, DashboardCatalog.WidgetType> types;
    private final Map<String, DashboardCatalog.DataSeries> dataSeries;
    private final List<FieldError> errors = new ArrayList<>();

    private DashboardWriter(DashboardCatalog catalog)
    {
        this.types = catalog.widgetTypes().stream()
                        .collect(Collectors.toMap(DashboardCatalog.WidgetType::type, Function.identity()));
        this.dataSeries = catalog.dataSeries().stream().collect(
                        Collectors.toMap(DashboardCatalog.DataSeries::uuid, Function.identity(), (a, b) -> a));
    }

    /* package */ static Dashboard create(Client client, DashboardCatalog catalog, JsonObject body)
    {
        var writer = new DashboardWriter(catalog);
        var dashboard = writer.read(body);

        if (!writer.errors.isEmpty())
            throw ApiException.validation(writer.errors);

        client.addDashboard(dashboard);
        // not touch(): the open dashboard view learns of the new one only through a model update
        client.markDirty();
        return dashboard;
    }

    private Dashboard read(JsonObject body)
    {
        rejectUnknownFields(body, DASHBOARD_FIELDS, "");

        var dashboard = new Dashboard(UUID.randomUUID().toString());

        readName(body.get("name"), dashboard);
        readColumns(body.get("columns"), dashboard);
        return dashboard;
    }

    private void readName(JsonElement name, Dashboard dashboard)
    {
        if (name == null || name.isJsonNull())
            required("name");
        else if (!isString(name))
            invalidType("name", "must be a string");
        else if (name.getAsString().isBlank())
            required("name");
        else
            dashboard.setName(name.getAsString());
    }

    private void readColumns(JsonElement columns, Dashboard dashboard)
    {
        if (columns == null || columns.isJsonNull())
            required("columns");
        else if (!columns.isJsonArray())
            invalidType("columns", "must be an array");
        else if (columns.getAsJsonArray().isEmpty())
            required("columns");
        else
        {
            int index = 0;
            for (JsonElement column : columns.getAsJsonArray())
                dashboard.getColumns().add(readColumn(column, "columns[" + index++ + "]"));
        }
    }

    /**
     * Replaces the dashboard by one with the same id at the same position: the
     * name and the columns that are sent, the rest as it was. Replacing rather
     * than editing in place lets an open dashboard view see the change.
     */
    /** Dashboard#copy drops the column widths */
    private static Dashboard.Column copy(Dashboard.Column column)
    {
        var copy = new Dashboard.Column();
        copy.setWeight(column.getWeight());
        column.getWidgets().forEach(widget -> copy.getWidgets().add(widget.copy()));
        return copy;
    }

    /* package */ static Dashboard update(Client client, DashboardCatalog catalog, Dashboard current,
                    JsonObject body)
    {
        var writer = new DashboardWriter(catalog);
        writer.rejectUnknownFields(body, DASHBOARD_FIELDS, "");
        if (!body.has("name") && !body.has("columns"))
            writer.required("name");

        var updated = new Dashboard(current.getId());
        updated.setName(current.getName());
        updated.getConfiguration().putAll(current.getConfiguration());

        if (body.has("name"))
            writer.readName(body.get("name"), updated);
        if (body.has("columns"))
            writer.readColumns(body.get("columns"), updated);
        else
            current.getColumns().forEach(column -> updated.getColumns().add(copy(column)));

        if (!writer.errors.isEmpty())
            throw ApiException.validation(writer.errors);

        int index = client.getDashboards().toList().indexOf(current);
        client.removeDashboard(current);
        client.addDashboard(index, updated);
        client.markDirty();
        return updated;
    }

    private Dashboard.Column readColumn(JsonElement element, String path)
    {
        var column = new Dashboard.Column();
        if (!element.isJsonObject())
        {
            invalidType(path, "must be an object");
            return column;
        }

        var json = element.getAsJsonObject();
        rejectUnknownFields(json, COLUMN_FIELDS, path + ".");

        var width = json.get("relativeWidth");
        if (width != null && !width.isJsonNull())
        {
            if (!isWholeNumber(width))
                invalidType(path + ".relativeWidth", "must be a whole number");
            else if (width.getAsLong() < 1 || width.getAsLong() > 100)
                invalidRange(path + ".relativeWidth", "must be between 1 and 100");
            else
                column.setWeight(width.getAsInt());
        }

        var widgets = json.get("widgets");
        if (widgets != null && !widgets.isJsonNull())
        {
            if (!widgets.isJsonArray())
            {
                invalidType(path + ".widgets", "must be an array");
            }
            else
            {
                int index = 0;
                for (JsonElement widget : widgets.getAsJsonArray())
                    column.getWidgets().add(readWidget(widget, path + ".widgets[" + index++ + "]"));
            }
        }

        return column;
    }

    private Dashboard.Widget readWidget(JsonElement element, String path)
    {
        var widget = new Dashboard.Widget();
        if (!element.isJsonObject())
        {
            invalidType(path, "must be an object");
            return widget;
        }

        var json = element.getAsJsonObject();
        rejectUnknownFields(json, WIDGET_FIELDS, path + ".");

        var configuration = readConfiguration(json.get("configuration"), path + ".configuration");

        var typeName = json.get("type");
        DashboardCatalog.WidgetType type = null;
        if (typeName == null || typeName.isJsonNull())
            required(path + ".type");
        else if (!isString(typeName))
            invalidType(path + ".type", "must be a string");
        else
        {
            type = types.get(typeName.getAsString());
            if (type == null)
                invalidValue(path + ".type", "is not a widget type of this application");
        }

        var label = json.get("label");
        if (label != null && !label.isJsonNull() && !isString(label))
            invalidType(path + ".label", "must be a string");

        // without a known type there is nothing to check the entries against
        if (type == null)
            return widget;

        widget.setType(type.type());
        widget.setLabel(label != null && isString(label) ? label.getAsString() : type.label());
        widget.getConfiguration().putAll(type.defaultConfiguration());

        var settings = type.settings().stream()
                        .collect(Collectors.toMap(DashboardCatalog.Setting::key, Function.identity(), (a, b) -> a));

        for (var entry : configuration.entrySet())
        {
            var field = path + ".configuration." + entry.getKey();
            var setting = settings.get(entry.getKey());
            if (setting == null)
            {
                unknownField(field, "is not a setting of widget type " + type.type());
                continue;
            }

            var problem = check(setting, entry.getValue());
            if (problem != null)
                invalidValue(field, problem);
            else
                widget.getConfiguration().put(entry.getKey(), entry.getValue());
        }

        return widget;
    }

    /** null if the value is one the setting takes, otherwise what is wrong with it */
    private String check(DashboardCatalog.Setting setting, String value)
    {
        // a single value may itself contain a comma, as a filter over several accounts does
        var values = setting.multiple() ? List.of(value.split(",", -1)) : List.of(value);

        switch (setting.kind())
        {
            case "choice":
                var choices = setting.choices().stream().map(DashboardCatalog.Choice::value)
                                .collect(Collectors.toSet());
                return choices.containsAll(values) ? null : "is not one of the choices of this setting";
            case "boolean":
                return "true".equals(value) || "false".equals(value) ? null : "must be true or false";
            case "integer", "amount":
                return isLong(value) ? null : "must be a whole number";
            case "rate":
                return isFiniteDouble(value) ? null : "must be a decimal number";
            case "data-series":
                for (String item : values)
                {
                    // a chart stores each series as uuid;color;line style;... after the uuid
                    var series = dataSeries.get(item.split(";", 2)[0]);
                    if (series == null)
                        return "is not a data series of this file";
                    if (series.derived() && !setting.multiple())
                        return "is a derived data series, which this setting does not take";
                }
                return null;
            case "reporting-period":
                return isReportingPeriod(value) ? null : "is not a reporting period code";
            case "text":
                return null;
            default:
                // a kind this version does not know how to check must not be written blindly
                return "cannot be set through the API";
        }
    }

    private Map<String, String> readConfiguration(JsonElement element, String path)
    {
        var configuration = new LinkedHashMap<String, String>();
        if (element == null || element.isJsonNull())
            return configuration;

        if (!element.isJsonObject())
        {
            invalidType(path, "must be an object");
            return configuration;
        }

        for (var entry : element.getAsJsonObject().entrySet())
        {
            if (isString(entry.getValue()))
                configuration.put(entry.getKey(), entry.getValue().getAsString());
            else
                invalidType(path + "." + entry.getKey(), "must be a string");
        }
        return configuration;
    }

    private void rejectUnknownFields(JsonObject json, Set<String> known, String prefix)
    {
        for (String key : json.keySet())
        {
            if (!known.contains(key))
                unknownField(prefix + key, "is not a field of this object");
        }
    }

    private static boolean isReportingPeriod(String code)
    {
        try
        {
            ReportingPeriod.from(code);
            return true;
        }
        catch (IOException | RuntimeException e)
        {
            return false;
        }
    }

    private static boolean isString(JsonElement value)
    {
        return value.isJsonPrimitive() && value.getAsJsonPrimitive().isString();
    }

    private static boolean isWholeNumber(JsonElement value)
    {
        return value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber() && isLong(value.getAsString());
    }

    private static boolean isLong(String value)
    {
        try
        {
            Long.parseLong(value);
            return true;
        }
        catch (NumberFormatException e)
        {
            return false;
        }
    }

    private static boolean isFiniteDouble(String value)
    {
        try
        {
            return Double.isFinite(Double.parseDouble(value));
        }
        catch (NumberFormatException e)
        {
            return false;
        }
    }

    private void required(String field)
    {
        errors.add(new FieldError(field, "required", "is required"));
    }

    private void invalidType(String field, String message)
    {
        errors.add(new FieldError(field, "invalid-type", message));
    }

    private void invalidValue(String field, String message)
    {
        errors.add(new FieldError(field, "invalid-value", message));
    }

    private void invalidRange(String field, String message)
    {
        errors.add(new FieldError(field, "invalid-range", message));
    }

    private void unknownField(String field, String message)
    {
        errors.add(new FieldError(field, "unknown-field", message));
    }
}
