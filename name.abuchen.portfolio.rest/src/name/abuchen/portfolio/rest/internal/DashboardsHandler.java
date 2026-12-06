package name.abuchen.portfolio.rest.internal;

import com.google.gson.JsonElement;

import name.abuchen.portfolio.model.Client;
import name.abuchen.portfolio.model.Dashboard;

public final class DashboardsHandler
{
    private DashboardsHandler()
    {
    }

    public static JsonElement list(Client client)
    {
        return EntityJson.envelope(client.getDashboards().toList(), EntityJson::toSummaryJson);
    }

    public static JsonElement get(Client client, String uuid)
    {
        return EntityJson.toJson(Entities.byUuid(client.getDashboards().toList(), Dashboard::getId, uuid));
    }
}
