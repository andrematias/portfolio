package name.abuchen.portfolio.rest.internal;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;

import name.abuchen.portfolio.model.Client;
import name.abuchen.portfolio.model.Dashboard;
import name.abuchen.portfolio.rest.spi.DashboardCatalog;

public final class DashboardsHandler
{
    private DashboardsHandler()
    {
    }

    public static JsonElement list(Client client)
    {
        return EntityJson.envelope(client.getDashboards().toList(), EntityJson::toSummaryJson);
    }

    public static JsonElement widgetTypes(DashboardCatalog catalog)
    {
        var json = EntityJson.envelope(catalog.widgetTypes(), EntityJson::toJson);
        var dataSeries = new JsonArray();
        catalog.dataSeries().forEach(series -> dataSeries.add(EntityJson.toJson(series)));
        json.add("dataSeries", dataSeries); //$NON-NLS-1$
        return json;
    }

    public static JsonElement get(Client client, String uuid)
    {
        return EntityJson.toJson(Entities.byUuid(client.getDashboards().toList(), Dashboard::getId, uuid));
    }
}
