package name.abuchen.portfolio.rest;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.function.BiFunction;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;

import name.abuchen.portfolio.model.Client;
import name.abuchen.portfolio.money.ExchangeRateProviderFactory;
import name.abuchen.portfolio.rest.internal.AccountsHandler;
import name.abuchen.portfolio.rest.internal.ApiException;
import name.abuchen.portfolio.rest.internal.ColumnViewsHandler;
import name.abuchen.portfolio.rest.internal.DashboardChangeLog;
import name.abuchen.portfolio.rest.internal.DashboardsHandler;
import name.abuchen.portfolio.rest.internal.EntityChangeLog;
import name.abuchen.portfolio.rest.internal.FibonacciHandler;
import name.abuchen.portfolio.rest.internal.FileResolver;
import name.abuchen.portfolio.rest.internal.FilesHandler;
import name.abuchen.portfolio.rest.internal.HoldingsHandler;
import name.abuchen.portfolio.rest.internal.InstrumentChangeLog;
import name.abuchen.portfolio.rest.internal.InstrumentPerformanceHandler;
import name.abuchen.portfolio.rest.internal.OpenApiHandler;
import name.abuchen.portfolio.rest.internal.PairingHandler;
import name.abuchen.portfolio.rest.internal.PerformanceHandler;
import name.abuchen.portfolio.rest.internal.PortfoliosHandler;
import name.abuchen.portfolio.rest.internal.PricesHandler;
import name.abuchen.portfolio.rest.internal.Request;
import name.abuchen.portfolio.rest.internal.Response;
import name.abuchen.portfolio.rest.internal.Router;
import name.abuchen.portfolio.rest.internal.SaveChangeLog;
import name.abuchen.portfolio.rest.internal.SaveHandler;
import name.abuchen.portfolio.rest.internal.SecuritiesHandler;
import name.abuchen.portfolio.rest.internal.TaxonomiesHandler;
import name.abuchen.portfolio.rest.internal.TradesHandler;
import name.abuchen.portfolio.rest.internal.TransactionChangeLog;
import name.abuchen.portfolio.rest.internal.TransactionsHandler;
import name.abuchen.portfolio.rest.internal.VersionHandler;
import name.abuchen.portfolio.rest.internal.mcp.McpEndpoint;
import name.abuchen.portfolio.rest.spi.HostApplication;
import name.abuchen.portfolio.rest.spi.OpenFile;

/**
 * Registers all v1 routes, and the MCP endpoint that dispatches into them.
 * Reads and writes are marshalled to the UI thread;
 * writes are additionally rejected with 423 while an application-modal dialog
 * is open or the user edits a table cell. Calculation endpoints only resolve
 * the {file} scope on the UI thread and compute on the HTTP worker thread.
 */
public final class ApiRoutes
{
    /** Shared query parameters for the instrument performance list and item routes. */
    private static final String[] INSTRUMENT_PERFORMANCE_PARAMS = { "openingDate", "closingDate", //$NON-NLS-1$ //$NON-NLS-2$
                    "reportingCurrency", "costMethod", "taxesAndFees", "metrics" }; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$

    /** Query parameters shared by both trade routes. */
    private static final String[] TRADE_PARAMS = { "status", "grouping", "costMethod", "taxesAndFees", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
                    "reportingCurrency" }; //$NON-NLS-1$

    private ApiRoutes()
    {
    }

    public static Router create(FileAccessRegistry registry, HostApplication host, PairingService pairing)
    {
        var router = new Router();
        var resolver = new FileResolver(registry, host);
        var files = new FilesHandler(registry, host);

        // the MCP front door: registered on this same table and dispatching
        // back into it, so the forty-two tools cannot drift from the routes they
        // are - and GET and DELETE get the router's own 405
        McpEndpoint.register(router);

        // the API's own description: a static resource, no UI thread, no auth
        router.add("GET", RestApiConstants.OPENAPI_ENDPOINT, request -> OpenApiHandler.serve()); //$NON-NLS-1$

        // the contract version: likewise static, and cheap enough to poll
        router.add("GET", RestApiConstants.VERSION_ENDPOINT, request -> VersionHandler.serve()); //$NON-NLS-1$

        // pairing endpoints run on the HTTP worker thread: the service is
        // thread-safe and prompting the user is asynchronous by contract
        router.add("POST", "/v1/auth/requests", //$NON-NLS-1$ //$NON-NLS-2$
                        request -> PairingHandler.create(pairing, parseObject(request)));
        router.add("GET", "/v1/auth/requests/{id}", //$NON-NLS-1$ //$NON-NLS-2$
                        request -> PairingHandler.poll(pairing, request.pathParam("id"))); //$NON-NLS-1$

        router.add("GET", "/v1/files", onUiThread(host, files::list)); //$NON-NLS-1$ //$NON-NLS-2$

        router.add("POST", "/v1/files/{file}/save", write(resolver, host, //$NON-NLS-1$ //$NON-NLS-2$
                        (file, req) -> {
                            var allowed = RestApiWorkspace.preferences().getBoolean(RestApiConstants.PREF_ALLOW_SAVE,
                                            false);
                            var result = SaveHandler.save(file, allowed);
                            if (result.get("saved").getAsBoolean()) //$NON-NLS-1$
                                SaveChangeLog.record(file.getLabel());
                            return Response.json(200, result);
                        }));

        router.add("GET", "/v1/files/{file}/instruments", read(resolver, host, //$NON-NLS-1$ //$NON-NLS-2$
                        (client, req) -> Response.json(200, SecuritiesHandler.list(client))));
        router.add("POST", "/v1/files/{file}/instruments", write(resolver, host, //$NON-NLS-1$ //$NON-NLS-2$
                        (file, req) -> {
                            var created = SecuritiesHandler.create(file.getClient(), parseObject(req));
                            EntityChangeLog.recordCreation(file.getLabel(), created.instrumentName());
                            return Response.json(201, created.entity());
                        }));
        // literal sub-collection: must precede the {uuid} route (Router is first-match)
        router.add("GET", "/v1/files/{file}/instruments/attribute-types", read(resolver, host, //$NON-NLS-1$ //$NON-NLS-2$
                        (client, req) -> Response.json(200, SecuritiesHandler.attributeTypes(client))));
        router.add("GET", "/v1/files/{file}/instruments/{uuid}", read(resolver, host, //$NON-NLS-1$ //$NON-NLS-2$
                        (client, req) -> Response.json(200, SecuritiesHandler.get(client, req.pathParam("uuid"))))); //$NON-NLS-1$
        router.add("PATCH", "/v1/files/{file}/instruments/{uuid}", write(resolver, host, //$NON-NLS-1$ //$NON-NLS-2$
                        (file, req) -> {
                            var result = SecuritiesHandler.patch(file.getClient(), req.pathParam("uuid"), //$NON-NLS-1$
                                            parseObject(req));
                            InstrumentChangeLog.record(file.getLabel(), result.instrumentName(), result.changes());
                            return Response.json(200, result.entity());
                        }));
        router.add("GET", "/v1/files/{file}/instruments/{uuid}/prices", read(resolver, host, //$NON-NLS-1$ //$NON-NLS-2$
                        (client, req) -> Response.json(200, PricesHandler.list(client, req.pathParam("uuid"))))); //$NON-NLS-1$
        router.add("PATCH", "/v1/files/{file}/instruments/{uuid}/prices", write(resolver, host, //$NON-NLS-1$ //$NON-NLS-2$
                        (file, req) -> {
                            var result = PricesHandler.patch(file.getClient(), req.pathParam("uuid"), //$NON-NLS-1$
                                            parseObject(req));
                            if (result.set() + result.removed() > 0)
                                InstrumentChangeLog.record(file.getLabel(), result.instrumentName(),
                                                List.of(new InstrumentChangeLog.Change("prices", //$NON-NLS-1$
                                                                "-" + result.removed(), "+" + result.set()))); //$NON-NLS-1$ //$NON-NLS-2$
                            return Response.json(200, result.entity());
                        }));
        router.add("GET", "/v1/files/{file}/instruments/{uuid}/fibonacci", read(resolver, host, //$NON-NLS-1$ //$NON-NLS-2$
                        (client, req) -> Response.json(200, FibonacciHandler.levels(client, req.pathParam("uuid"), //$NON-NLS-1$
                                        req.queryParam("from"), req.queryParam("to")))), //$NON-NLS-1$ //$NON-NLS-2$
                        "from", "to"); //$NON-NLS-1$ //$NON-NLS-2$
        router.add("DELETE", "/v1/files/{file}/instruments/{uuid}", write(resolver, host, //$NON-NLS-1$ //$NON-NLS-2$
                        (file, req) -> {
                            var name = SecuritiesHandler.delete(file.getClient(), req.pathParam("uuid")); //$NON-NLS-1$
                            InstrumentChangeLog.recordDeletion(file.getLabel(), name);
                            return Response.noContent();
                        }));

        router.add("GET", "/v1/files/{file}/cash-accounts", read(resolver, host, //$NON-NLS-1$ //$NON-NLS-2$
                        (client, req) -> Response.json(200, AccountsHandler.list(client))));
        router.add("POST", "/v1/files/{file}/cash-accounts", write(resolver, host, //$NON-NLS-1$ //$NON-NLS-2$
                        (file, req) -> {
                            var created = AccountsHandler.create(file.getClient(), parseObject(req));
                            EntityChangeLog.recordCreation(file.getLabel(), created.get("name").getAsString()); //$NON-NLS-1$
                            return Response.json(201, created);
                        }));
        router.add("GET", "/v1/files/{file}/cash-accounts/{uuid}", read(resolver, host, //$NON-NLS-1$ //$NON-NLS-2$
                        (client, req) -> Response.json(200, AccountsHandler.get(client, req.pathParam("uuid"))))); //$NON-NLS-1$
        router.add("GET", "/v1/files/{file}/cash-accounts/{uuid}/transactions", read(resolver, host, //$NON-NLS-1$ //$NON-NLS-2$
                        (client, req) -> Response.json(200,
                                        TransactionsHandler.listCash(client, req.pathParam("uuid"))))); //$NON-NLS-1$
        router.add("POST", "/v1/files/{file}/cash-accounts/{uuid}/transactions", write(resolver, host, //$NON-NLS-1$ //$NON-NLS-2$
                        (file, req) -> {
                            var created = TransactionsHandler.createCash(file.getClient(), req.pathParam("uuid"), //$NON-NLS-1$
                                            parseObject(req));
                            TransactionChangeLog.recordCreation(file.getLabel(), created.ownerName());
                            return Response.json(201, created.entity());
                        }));
        router.add("DELETE", "/v1/files/{file}/cash-accounts/{uuid}/transactions/{transaction}", //$NON-NLS-1$ //$NON-NLS-2$
                        write(resolver, host, (file, req) -> {
                            var account = TransactionsHandler.deleteCash(file.getClient(), req.pathParam("uuid"), //$NON-NLS-1$
                                            req.pathParam("transaction")); //$NON-NLS-1$
                            TransactionChangeLog.recordDeletion(file.getLabel(), account);
                            return Response.noContent();
                        }));

        router.add("GET", "/v1/files/{file}/investment-accounts", read(resolver, host, //$NON-NLS-1$ //$NON-NLS-2$
                        (client, req) -> Response.json(200, PortfoliosHandler.list(client))));
        router.add("POST", "/v1/files/{file}/investment-accounts", write(resolver, host, //$NON-NLS-1$ //$NON-NLS-2$
                        (file, req) -> {
                            var created = PortfoliosHandler.create(file.getClient(), parseObject(req));
                            EntityChangeLog.recordCreation(file.getLabel(), created.get("name").getAsString()); //$NON-NLS-1$
                            return Response.json(201, created);
                        }));
        router.add("GET", "/v1/files/{file}/investment-accounts/{uuid}", read(resolver, host, //$NON-NLS-1$ //$NON-NLS-2$
                        (client, req) -> Response.json(200, PortfoliosHandler.get(client, req.pathParam("uuid"))))); //$NON-NLS-1$
        router.add("GET", "/v1/files/{file}/investment-accounts/{uuid}/transactions", read(resolver, host, //$NON-NLS-1$ //$NON-NLS-2$
                        (client, req) -> Response.json(200,
                                        TransactionsHandler.listInvestment(client, req.pathParam("uuid"))))); //$NON-NLS-1$
        router.add("POST", "/v1/files/{file}/investment-accounts/{uuid}/transactions", write(resolver, host, //$NON-NLS-1$ //$NON-NLS-2$
                        (file, req) -> {
                            var created = TransactionsHandler.createTrade(file.getClient(), req.pathParam("uuid"), //$NON-NLS-1$
                                            parseObject(req));
                            TransactionChangeLog.recordCreation(file.getLabel(), created.ownerName());
                            return Response.json(201, created.entity());
                        }));
        router.add("DELETE", "/v1/files/{file}/investment-accounts/{uuid}/transactions/{transaction}", //$NON-NLS-1$ //$NON-NLS-2$
                        write(resolver, host, (file, req) -> {
                            var account = TransactionsHandler.deleteInvestment(file.getClient(), req.pathParam("uuid"), //$NON-NLS-1$
                                            req.pathParam("transaction")); //$NON-NLS-1$
                            TransactionChangeLog.recordDeletion(file.getLabel(), account);
                            return Response.noContent();
                        }));

        router.add("POST", "/v1/files/{file}/cash-transfers", write(resolver, host, //$NON-NLS-1$ //$NON-NLS-2$
                        (file, req) -> {
                            var created = TransactionsHandler.createCashTransfer(file.getClient(), parseObject(req));
                            TransactionChangeLog.recordTransfer(file.getLabel(), created.sourceName(),
                                            created.targetName());
                            return Response.json(201, created.entity());
                        }));
        router.add("POST", "/v1/files/{file}/investment-transfers", write(resolver, host, //$NON-NLS-1$ //$NON-NLS-2$
                        (file, req) -> {
                            var created = TransactionsHandler.createInvestmentTransfer(file.getClient(),
                                            parseObject(req));
                            TransactionChangeLog.recordTransfer(file.getLabel(), created.sourceName(),
                                            created.targetName());
                            return Response.json(201, created.entity());
                        }));

        router.add("GET", "/v1/files/{file}/taxonomies", read(resolver, host, //$NON-NLS-1$ //$NON-NLS-2$
                        (client, req) -> Response.json(200, TaxonomiesHandler.list(client))));
        router.add("POST", "/v1/files/{file}/taxonomies", write(resolver, host, //$NON-NLS-1$ //$NON-NLS-2$
                        (file, req) -> {
                            var created = TaxonomiesHandler.create(file.getClient(), parseObject(req));
                            EntityChangeLog.recordCreation(file.getLabel(), created.taxonomyName());
                            return Response.json(201, created.entity());
                        }));
        router.add("PATCH", "/v1/files/{file}/taxonomies/{taxonomy}/assignments", write(resolver, host, //$NON-NLS-1$ //$NON-NLS-2$
                        (file, req) -> {
                            var result = TaxonomiesHandler.patch(file.getClient(), req.pathParam("taxonomy"), //$NON-NLS-1$
                                            parseObject(req));
                            if (result.changed() > 0)
                                EntityChangeLog.recordTaxonomyChange(file.getLabel(), result.taxonomyName());
                            return Response.json(200, result.entity());
                        }));

        router.add("GET", "/v1/files/{file}/column-views/{table}", read(resolver, host, //$NON-NLS-1$ //$NON-NLS-2$
                        (client, req) -> Response.json(200, ColumnViewsHandler.list(client, req.pathParam("table"))))); //$NON-NLS-1$
        router.add("POST", "/v1/files/{file}/column-views/{table}", write(resolver, host, //$NON-NLS-1$ //$NON-NLS-2$
                        (file, req) -> {
                            var created = ColumnViewsHandler.create(file.getClient(), req.pathParam("table"), //$NON-NLS-1$
                                            parseObject(req));
                            EntityChangeLog.recordCreation(file.getLabel(), created.viewName());
                            return Response.json(201, created.entity());
                        }));

        router.add("GET", "/v1/files/{file}/dashboards", read(resolver, host, //$NON-NLS-1$ //$NON-NLS-2$
                        (client, req) -> Response.json(200, DashboardsHandler.list(client))));
        router.add("POST", "/v1/files/{file}/dashboards", write(resolver, host, //$NON-NLS-1$ //$NON-NLS-2$
                        (file, req) -> {
                            var created = DashboardsHandler.create(file.getClient(), file.getDashboardCatalog(),
                                            parseObject(req));
                            DashboardChangeLog.recordCreation(file.getLabel(),
                                            created.getAsJsonObject().get("name").getAsString()); //$NON-NLS-1$
                            return Response.json(201, created);
                        }));
        // literal sub-collection: must precede the {uuid} route (Router is first-match)
        router.add("GET", "/v1/files/{file}/dashboards/widget-types", readFile(resolver, host, //$NON-NLS-1$ //$NON-NLS-2$
                        (file, req) -> Response.json(200,
                                        DashboardsHandler.widgetTypes(file.getDashboardCatalog()))));
        router.add("GET", "/v1/files/{file}/dashboards/{uuid}", read(resolver, host, //$NON-NLS-1$ //$NON-NLS-2$
                        (client, req) -> Response.json(200, DashboardsHandler.get(client, req.pathParam("uuid"))))); //$NON-NLS-1$
        router.add("PATCH", "/v1/files/{file}/dashboards/{uuid}", write(resolver, host, //$NON-NLS-1$ //$NON-NLS-2$
                        (file, req) -> {
                            var updated = DashboardsHandler.update(file.getClient(), file.getDashboardCatalog(),
                                            req.pathParam("uuid"), parseObject(req)); //$NON-NLS-1$
                            DashboardChangeLog.recordUpdate(file.getLabel(),
                                            updated.getAsJsonObject().get("name").getAsString()); //$NON-NLS-1$
                            return Response.json(200, updated);
                        }));
        router.add("DELETE", "/v1/files/{file}/dashboards/{uuid}", write(resolver, host, //$NON-NLS-1$ //$NON-NLS-2$
                        (file, req) -> {
                            var name = DashboardsHandler.delete(file.getClient(), req.pathParam("uuid")); //$NON-NLS-1$
                            DashboardChangeLog.recordDeletion(file.getLabel(), name);
                            return Response.noContent();
                        }));

        router.add("GET", "/v1/files/{file}/holdings", calc(resolver, host, //$NON-NLS-1$ //$NON-NLS-2$
                        (context, req) -> Response.json(200, HoldingsHandler.list(context.client(), context.factory(),
                                        req.queryParam("date"), req.queryParam("reportingCurrency")))), //$NON-NLS-1$ //$NON-NLS-2$
                        "date", "reportingCurrency"); //$NON-NLS-1$ //$NON-NLS-2$

        router.add("GET", "/v1/files/{file}/performance", calc(resolver, host, //$NON-NLS-1$ //$NON-NLS-2$
                        (context, req) -> Response.json(200, PerformanceHandler.list(context.client(),
                                        context.factory(), req.queryParam("openingDate"), //$NON-NLS-1$
                                        req.queryParam("closingDate"), req.queryParam("reportingCurrency"), //$NON-NLS-1$ //$NON-NLS-2$
                                        req.queryParam("costMethod")))), //$NON-NLS-1$
                        "openingDate", "closingDate", "reportingCurrency", "costMethod"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$

        // the performance report broken down by instrument. Five segments like
        // /files/{file}/instruments/{uuid}, but segment 4 is a literal in both
        // and they differ, so first-match routing cannot confuse the two and no
        // registration-order guard is needed
        router.add("GET", "/v1/files/{file}/performance/instruments", calc(resolver, host, //$NON-NLS-1$ //$NON-NLS-2$
                        (context, req) -> Response.json(200, InstrumentPerformanceHandler.list(context.client(),
                                        context.factory(), req.queryParam("openingDate"), //$NON-NLS-1$
                                        req.queryParam("closingDate"), req.queryParam("reportingCurrency"), //$NON-NLS-1$ //$NON-NLS-2$
                                        req.queryParam("costMethod"), req.queryParam("taxesAndFees"), //$NON-NLS-1$ //$NON-NLS-2$
                                        req.queryParam("metrics")))), //$NON-NLS-1$
                        INSTRUMENT_PERFORMANCE_PARAMS);
        router.add("GET", "/v1/files/{file}/performance/instruments/{uuid}", calc(resolver, host, //$NON-NLS-1$ //$NON-NLS-2$
                        (context, req) -> Response.json(200, InstrumentPerformanceHandler.get(context.client(),
                                        context.factory(), req.pathParam("uuid"), req.queryParam("openingDate"), //$NON-NLS-1$ //$NON-NLS-2$
                                        req.queryParam("closingDate"), req.queryParam("reportingCurrency"), //$NON-NLS-1$ //$NON-NLS-2$
                                        req.queryParam("costMethod"), req.queryParam("taxesAndFees"), //$NON-NLS-1$ //$NON-NLS-2$
                                        req.queryParam("metrics")))), //$NON-NLS-1$
                        INSTRUMENT_PERFORMANCE_PARAMS);

        // matched trades for the whole file or one instrument sub-collection
        router.add("GET", "/v1/files/{file}/trades", calc(resolver, host, //$NON-NLS-1$ //$NON-NLS-2$
                        (context, req) -> Response.json(200, TradesHandler.list(context.client(), context.factory(),
                                        req.queryParam("status"), req.queryParam("grouping"), //$NON-NLS-1$ //$NON-NLS-2$
                                        req.queryParam("costMethod"), req.queryParam("taxesAndFees"), //$NON-NLS-1$ //$NON-NLS-2$
                                        req.queryParam("reportingCurrency")))), //$NON-NLS-1$
                        TRADE_PARAMS);
        router.add("GET", "/v1/files/{file}/instruments/{uuid}/trades", calc(resolver, host, //$NON-NLS-1$ //$NON-NLS-2$
                        (context, req) -> Response.json(200, TradesHandler.forInstrument(context.client(),
                                        context.factory(), req.pathParam("uuid"), req.queryParam("status"), //$NON-NLS-1$ //$NON-NLS-2$
                                        req.queryParam("grouping"), req.queryParam("costMethod"), //$NON-NLS-1$ //$NON-NLS-2$
                                        req.queryParam("taxesAndFees"), req.queryParam("reportingCurrency")))), //$NON-NLS-1$ //$NON-NLS-2$
                        TRADE_PARAMS);

        return router;
    }

    /**
     * Runs the handler on the UI thread. Everything that touches the open files
     * or the model must go through here - including resolving the {file}
     * segment, which reads the list of open files.
     */
    private static Router.Handler onUiThread(HostApplication host, Router.Handler handler)
    {
        return request -> host.syncExec(() -> handler.handle(request));
    }

    private static Router.Handler read(FileResolver resolver, HostApplication host,
                    BiFunction<Client, Request, Response> body)
    {
        return readFile(resolver, host, (file, request) -> body.apply(file.getClient(), request));
    }

    /** for a read that needs more of the open file than its model */
    private static Router.Handler readFile(FileResolver resolver, HostApplication host,
                    BiFunction<OpenFile, Request, Response> body)
    {
        return onUiThread(host, request -> {
            var resolved = resolver.resolve(request.pathParam("file")); //$NON-NLS-1$
            return body.apply(resolved.file(), request);
        });
    }

    /** what a calculation endpoint needs, fetched from the host on the UI thread */
    /* package */ record CalcContext(Client client, ExchangeRateProviderFactory factory)
    {
    }

    /**
     * For read-only calculation endpoints: resolves the {file} scope on the UI
     * thread, but runs the calculation itself on the HTTP worker thread so
     * that an expensive computation cannot freeze the UI. Deliberately without
     * a consistency guard: a concurrent user edit may - rarely - yield a
     * transiently inconsistent response or an internal error; retrying is
     * cheap for the client, blocking the UI is not.
     */
    private static Router.Handler calc(FileResolver resolver, HostApplication host,
                    BiFunction<CalcContext, Request, Response> body)
    {
        return request -> {
            var context = host.syncExec(() -> {
                var file = resolver.resolve(request.pathParam("file")).file(); //$NON-NLS-1$
                return new CalcContext(file.getClient(), file.getExchangeRateProviderFactory());
            });
            return body.apply(context, request);
        };
    }

    private static Router.Handler write(FileResolver resolver, HostApplication host,
                    BiFunction<OpenFile, Request, Response> body)
    {
        return onUiThread(host, request -> {
            // resolve first: an unknown file is a 404 even while the user edits
            var resolved = resolver.resolve(request.pathParam("file")); //$NON-NLS-1$

            if (host.isUserEditing())
                throw ApiException.locked();

            return body.apply(resolved.file(), request);
        });
    }

    private static JsonObject parseObject(Request request)
    {
        try
        {
            var element = JsonParser.parseString(new String(request.body(), StandardCharsets.UTF_8));
            if (!element.isJsonObject())
                throw ApiException.badRequest("request body must be a JSON object"); //$NON-NLS-1$
            return element.getAsJsonObject();
        }
        catch (JsonSyntaxException e)
        {
            throw ApiException.badRequest("request body is not valid JSON"); //$NON-NLS-1$
        }
    }
}
