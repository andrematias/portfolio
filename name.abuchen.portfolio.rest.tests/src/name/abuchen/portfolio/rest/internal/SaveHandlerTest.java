package name.abuchen.portfolio.rest.internal;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;

import java.io.IOException;

import org.junit.Assert;
import org.junit.Test;

import name.abuchen.portfolio.model.Client;
import name.abuchen.portfolio.money.ExchangeRateProviderFactory;
import name.abuchen.portfolio.rest.spi.DashboardCatalog;
import name.abuchen.portfolio.rest.spi.OpenFile;

@SuppressWarnings("nls")
public class SaveHandlerTest
{
    private static final class File implements OpenFile
    {
        boolean dirty;
        IOException failure;
        int saves;

        @Override
        public String getPath()
        {
            return "/tmp/test.portfolio";
        }

        @Override
        public String getLabel()
        {
            return "test.portfolio";
        }

        @Override
        public Client getClient()
        {
            return new Client();
        }

        @Override
        public ExchangeRateProviderFactory getExchangeRateProviderFactory()
        {
            return null;
        }

        @Override
        public DashboardCatalog getDashboardCatalog()
        {
            return null;
        }

        @Override
        public boolean isDirty()
        {
            return dirty;
        }

        @Override
        public void save() throws IOException
        {
            if (failure != null)
                throw failure;
            saves++;
            dirty = false;
        }
    }

    @Test
    public void testRefusedUnlessAllowed()
    {
        var file = new File();
        file.dirty = true;
        try
        {
            SaveHandler.save(file, false);
            Assert.fail("expected a conflict");
        }
        catch (ApiException e)
        {
            assertThat(e.getStatus(), is(409));
        }
        assertThat(file.saves, is(0));
    }

    @Test
    public void testSavesOnlyWhatChanged()
    {
        var file = new File();
        assertThat(SaveHandler.save(file, true).get("saved").getAsBoolean(), is(false));
        assertThat(file.saves, is(0));

        file.dirty = true;
        assertThat(SaveHandler.save(file, true).get("saved").getAsBoolean(), is(true));
        assertThat(file.saves, is(1));
    }

    @Test
    public void testAFailedWriteIsAServerError()
    {
        var file = new File();
        file.dirty = true;
        file.failure = new IOException("disk full");
        try
        {
            SaveHandler.save(file, true);
            Assert.fail("expected a failure");
        }
        catch (ApiException e)
        {
            assertThat(e.getStatus(), is(500));
        }
    }
}
