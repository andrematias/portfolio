package name.abuchen.portfolio.rest.internal;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.is;

import org.junit.Assert;
import org.junit.Test;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import name.abuchen.portfolio.model.Client;
import name.abuchen.portfolio.model.Taxonomy;

@SuppressWarnings("nls")
public class ColumnViewsTest
{
    private static JsonObject json(String body)
    {
        return JsonParser.parseString(body.replace('\'', '"')).getAsJsonObject();
    }

    @Test
    public void testCreateStoresTheColumnConfigurationOfTheTable()
    {
        var client = new Client();
        var taxonomy = new Taxonomy("Classes");
        client.addTaxonomy(taxonomy);

        var result = ColumnViewsHandler.create(client, "securities-performance", json(
                        "{'name':'Position','columns':[{'id':'name'},{'id':'mv','width':120},{'id':'" + taxonomy.getId()
                                        + "'}]}"));
        assertThat(result.entity().get("name").getAsString(), is("Position"));

        var configuration = client.getSettings()
                        .getConfigurationSet("name.abuchen.portfolio.ui.views.SecuritiesPerformanceView")
                        .getConfigurations().findFirst().orElseThrow();
        assertThat(configuration.getData(), is("{\"items\":[{\"id\":\"name\",\"width\":300},{\"id\":\"mv\",\"width\":120},"
                        + "{\"id\":\"" + taxonomy.getId() + "\",\"width\":100}]}"));

        var listed = ColumnViewsHandler.list(client, "securities-performance").getAsJsonArray("items").get(0)
                        .getAsJsonObject();
        assertThat(listed.getAsJsonArray("columns").size(), is(3));
    }

    @Test
    public void testUnknownColumnsAndTablesAreRejected()
    {
        var client = new Client();
        try
        {
            ColumnViewsHandler.create(client, "securities-performance",
                            json("{'name':'X','columns':[{'id':'mv'},{'id':'mv'},{'id':'nope','width':5}]}"));
            Assert.fail("expected a validation failure");
        }
        catch (ApiException e)
        {
            assertThat(e.getErrors().stream().map(error -> error.field() + " " + error.code()).toList(),
                            contains("columns[1].id invalid-value", "columns[2].id invalid-value",
                                            "columns[2].width invalid-range"));
        }

        try
        {
            ColumnViewsHandler.list(client, "nope");
            Assert.fail("expected not found");
        }
        catch (ApiException e)
        {
            assertThat(e.getStatus(), is(404));
        }
    }
}
