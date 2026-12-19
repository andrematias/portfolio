package name.abuchen.portfolio.rest.internal;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.is;

import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import name.abuchen.portfolio.model.Classification;
import name.abuchen.portfolio.model.Client;
import name.abuchen.portfolio.model.Security;
import name.abuchen.portfolio.model.Taxonomy;

@SuppressWarnings("nls")
public class TaxonomiesWriteTest
{
    private Client client;
    private Security stock;

    @Before
    public void setUp()
    {
        client = new Client();
        stock = new Security("Stock", "BRL");
        client.addSecurity(stock);
    }

    private static JsonObject json(String body)
    {
        return JsonParser.parseString(body.replace('\'', '"')).getAsJsonObject();
    }

    private Taxonomy createIncomeTax()
    {
        var result = TaxonomiesHandler.create(client, json("{'template':'br-income-tax','name':'IR'}"));
        assertThat(result.entity().get("name").getAsString(), is("IR"));
        return client.getTaxonomies().get(0);
    }

    private static Classification byKey(Taxonomy taxonomy, String key)
    {
        return taxonomy.getAllClassifications().stream().filter(c -> key.equals(c.getKey())).findFirst()
                        .orElseThrow();
    }

    @Test
    public void testCreateFromTemplateAndPlaceAnInstrument()
    {
        var taxonomy = createIncomeTax();
        var stocks = byKey(taxonomy, "acoes_br");

        var result = TaxonomiesHandler.patch(client, taxonomy.getId(), json("{'assignments':[{'instrument':'"
                        + stock.getUUID() + "','classification':'" + stocks.getId() + "'}]}"));
        assertThat(result.changed(), is(1));
        assertThat(taxonomy.getClassifications(stock), contains(stocks));
        assertThat(stocks.getAssignments().get(0).getWeight(), is(Classification.ONE_HUNDRED_PERCENT));

        var again = TaxonomiesHandler.patch(client, taxonomy.getId(), json("{'assignments':[{'instrument':'"
                        + stock.getUUID() + "','classification':'" + stocks.getId() + "'}]}"));
        assertThat(again.changed(), is(0));

        var listed = TaxonomiesHandler.list(client).getAsJsonObject().getAsJsonArray("items").get(0)
                        .getAsJsonObject().getAsJsonArray("classifications");
        var item = listed.asList().stream().map(e -> e.getAsJsonObject())
                        .filter(c -> c.get("key").getAsString().equals("acoes_br")).findFirst().orElseThrow();
        assertThat(item.get("parentId").isJsonNull(), is(true));
        var assignment = item.getAsJsonArray("assignments").get(0).getAsJsonObject();
        assertThat(assignment.get("instrument").getAsString(), is(stock.getUUID()));
        assertThat(assignment.get("weight").getAsBigDecimal().compareTo(java.math.BigDecimal.ONE), is(0));
    }

    @Test
    public void testMoveReplacesAndNullTakesOut()
    {
        var taxonomy = createIncomeTax();
        var stocks = byKey(taxonomy, "acoes_br");
        var crypto = byKey(taxonomy, "cripto");
        stocks.addAssignment(new Classification.Assignment(stock));

        TaxonomiesHandler.patch(client, taxonomy.getId(), json("{'assignments':[{'instrument':'" + stock.getUUID()
                        + "','classification':'" + crypto.getId() + "','weight':0.5}]}"));
        assertThat(taxonomy.getClassifications(stock), contains(crypto));
        assertThat(crypto.getAssignments().get(0).getWeight(), is(Classification.ONE_HUNDRED_PERCENT / 2));

        var result = TaxonomiesHandler.patch(client, taxonomy.getId(),
                        json("{'assignments':[{'instrument':'" + stock.getUUID() + "','classification':null}]}"));
        assertThat(result.changed(), is(1));
        assertThat(taxonomy.getClassifications(stock).isEmpty(), is(true));
    }

    @Test
    public void testNothingIsAppliedWhenOneEntryIsWrong()
    {
        var taxonomy = createIncomeTax();
        var stocks = byKey(taxonomy, "acoes_br");
        try
        {
            TaxonomiesHandler.patch(client, taxonomy.getId(), json("{'assignments':[{'instrument':'"
                            + stock.getUUID() + "','classification':'" + stocks.getId() + "'},{'instrument':'"
                            + stock.getUUID() + "','classification':'" + stocks.getId() + "'},"
                            + "{'instrument':'nope','classification':'nope','weight':2},{'instrument':'"
                            + stock.getUUID() + "'}],'x':1}"));
            Assert.fail("expected a validation failure");
        }
        catch (ApiException e)
        {
            assertThat(e.getStatus(), is(422));
            assertThat(e.getErrors().stream().map(error -> error.field() + " " + error.code()).toList(),
                            contains("x unknown-field", "assignments[1].instrument invalid-value",
                                            "assignments[2].instrument invalid-value",
                                            "assignments[2].classification invalid-value",
                                            "assignments[2].weight invalid-range",
                                            "assignments[3].classification required",
                                            "assignments[3].instrument invalid-value"));
        }
        assertThat(taxonomy.getClassifications(stock).isEmpty(), is(true));
    }

    @Test
    public void testUnknownTemplateIsRejected()
    {
        try
        {
            TaxonomiesHandler.create(client, json("{'template':'nope'}"));
            Assert.fail("expected a validation failure");
        }
        catch (ApiException e)
        {
            assertThat(e.getErrors().get(0).field(), is("template"));
            assertThat(client.getTaxonomies().isEmpty(), is(true));
        }
    }
}
