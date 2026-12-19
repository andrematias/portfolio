package name.abuchen.portfolio.rest.spi;

import java.io.IOException;

import name.abuchen.portfolio.model.Client;
import name.abuchen.portfolio.money.ExchangeRateProviderFactory;

/**
 * A portfolio file currently open in the application. Implemented by the UI
 * plugin, backed by ClientInput.
 */
public interface OpenFile
{
    /** absolute file path; unique per machine and the identity key */
    String getPath();

    String getLabel();

    Client getClient();

    /**
     * The host's exchange rate factory for this file. The factory registers a
     * listener on the client, so its lifecycle must be owned by whoever owns
     * the file - the REST plugin must never construct (and thereby leak) one
     * per request.
     */
    ExchangeRateProviderFactory getExchangeRateProviderFactory();

    /** must be called on the UI thread */
    DashboardCatalog getDashboardCatalog();

    /** true if the file has changes not yet written to disk; must be called on the UI thread */
    default boolean isDirty()
    {
        return false;
    }

    /**
     * Writes the file to its path, as the user's Save does, without any dialog;
     * must be called on the UI thread.
     */
    default void save() throws IOException
    {
        throw new UnsupportedOperationException();
    }
}
