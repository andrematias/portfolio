package name.abuchen.portfolio.rest.internal;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import name.abuchen.portfolio.model.Client;
import name.abuchen.portfolio.model.ConfigurationSet;
import name.abuchen.portfolio.model.ConfigurationSet.Configuration;
import name.abuchen.portfolio.model.Taxonomy;
import name.abuchen.portfolio.rest.internal.ApiException.FieldError;

/**
 * Lists and creates the named column sets ("views") a table of the application
 * offers above it. A view is stored in the file as the column configuration the
 * table reads when it is opened.
 */
@SuppressWarnings("nls")
public final class ColumnViewsHandler
{
    /** what a write did, for the response and the change log */
    public record Result(String viewName, JsonObject entity)
    {
    }

    /** the tables that can be written to, by their API name: the key of their configuration set */
    private static final Map<String, String> TABLES = Map.of("securities-performance",
                    "name.abuchen.portfolio.ui.views.SecuritiesPerformanceView");

    /** the column ids of the securities performance table, besides one per taxonomy */
    private static final Set<String> SECURITIES_PERFORMANCE_COLUMNS = Set.of("name", "shares", "quote", "5",
                    "changeonpreviousamount", "mv", "pv", "pvmvavg", "fees", "taxes", "isin", "symbol", "wkn", "note",
                    "pp", "ppmvavg", "grosspp", "grossppmvavg", "twror", "ttwror_pa", "izf", "capitalgains",
                    "capitalgains%", "capitalgainsmvavg", "capitalgainsmvavg%", "delta", "delta%", "cg", "cgforex",
                    "ucg", "ucgforex", "cgMA", "cgforexMA", "ucgMA", "ucgforexMA", "sumdiv", "d%", "d%mvavg",
                    "d%peryear", "dcount", "dlast", "dperiod", "mdd", "mddduration", "vola", "semivola",
                    "quoteReportingCurrency", "filter:shares", "filter:pv", "filter:mv", "filter:sumdiv",
                    "filter:twror", "filter:izf");

    private static final Set<String> FIELDS = Set.of("name", "columns");
    private static final Set<String> COLUMN_FIELDS = Set.of("id", "width");
    private static final int DEFAULT_WIDTH = 100;

    private ColumnViewsHandler()
    {
    }

    private static ConfigurationSet set(Client client, String table)
    {
        var key = TABLES.get(table);
        if (key == null)
            throw ApiException.notFound();
        return client.getSettings().getConfigurationSet(key);
    }

    public static JsonObject list(Client client, String table)
    {
        var items = new JsonArray();
        set(client, table).getConfigurations().forEach(c -> items.add(toJson(c)));
        return EntityJson.envelope(items);
    }

    private static JsonObject toJson(Configuration configuration)
    {
        var json = new JsonObject();
        json.addProperty("id", configuration.getUUID());
        json.addProperty("name", configuration.getName());
        var columns = new JsonArray();
        var data = configuration.getData();
        if (data != null && data.startsWith("{"))
        {
            var items = JsonParser.parseString(data).getAsJsonObject().getAsJsonArray("items");
            if (items != null)
                items.forEach(item -> {
                    var column = new JsonObject();
                    column.add("id", item.getAsJsonObject().get("id"));
                    column.add("width", item.getAsJsonObject().get("width"));
                    columns.add(column);
                });
        }
        json.add("columns", columns);
        return json;
    }

    public static Result create(Client client, String table, JsonObject body)
    {
        var set = set(client, table);

        var errors = new ArrayList<FieldError>();
        for (var field : body.keySet())
        {
            if (!FIELDS.contains(field))
                errors.add(new FieldError(field, "unknown-field", "unknown or not writable field"));
        }
        var name = Fields.text(body, "name", true, errors);

        var allowed = new HashSet<>(SECURITIES_PERFORMANCE_COLUMNS);
        client.getTaxonomies().stream().map(Taxonomy::getId).forEach(allowed::add);

        var items = new JsonArray();
        var columns = body.get("columns");
        if (columns == null || columns.isJsonNull())
            errors.add(new FieldError("columns", "required", "required"));
        else if (!columns.isJsonArray() || columns.getAsJsonArray().isEmpty())
            errors.add(new FieldError("columns", "invalid-type", "must be a non-empty array"));
        else
            read(columns.getAsJsonArray(), allowed, items, errors);

        if (!errors.isEmpty())
            throw ApiException.validation(errors);

        var data = new JsonObject();
        data.add("items", items);
        var configuration = new Configuration(name, new Gson().toJson(data));
        set.add(configuration);
        client.markDirty();
        return new Result(name, toJson(configuration));
    }

    private static void read(JsonArray columns, Set<String> allowed, JsonArray items, List<FieldError> errors)
    {
        var seen = new HashSet<String>();
        for (int index = 0; index < columns.size(); index++)
        {
            var path = "columns[" + index + "]";
            var element = columns.get(index);
            if (!element.isJsonObject())
            {
                errors.add(new FieldError(path, "invalid-type", "must be an object"));
                continue;
            }
            var column = element.getAsJsonObject();
            for (var field : column.keySet())
            {
                if (!COLUMN_FIELDS.contains(field))
                    errors.add(new FieldError(path + "." + field, "unknown-field", "unknown field"));
            }

            var nested = new ArrayList<FieldError>();
            var id = Fields.text(column, "id", true, nested);
            if (id != null && !allowed.contains(id))
                nested.add(new FieldError("id", "invalid-value", "not a column of this table"));
            else if (id != null && !seen.add(id))
                nested.add(new FieldError("id", "invalid-value", "the same column appears twice"));

            int width = DEFAULT_WIDTH;
            var w = column.get("width");
            if (w != null && !w.isJsonNull())
            {
                if (!w.isJsonPrimitive() || !w.getAsJsonPrimitive().isNumber())
                    nested.add(new FieldError("width", "invalid-type", "must be a whole number"));
                else if (w.getAsDouble() < 20 || w.getAsDouble() > 1000 || w.getAsDouble() != Math.rint(w.getAsDouble()))
                    nested.add(new FieldError("width", "invalid-range", "a whole number of pixels from 20 to 1000"));
                else
                    width = w.getAsInt();
            }
            else if ("name".equals(id))
            {
                width = 300;
            }

            for (var error : nested)
                errors.add(new FieldError(path + "." + error.field(), error.code(), error.message()));

            if (nested.isEmpty())
            {
                var item = new JsonObject();
                item.addProperty("id", id);
                item.addProperty("width", width);
                items.add(item);
            }
        }
    }
}
