package name.abuchen.portfolio.online.impl;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.comparesEqualTo;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.is;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Optional;

import org.junit.Assert;
import org.junit.Test;

@SuppressWarnings("nls")
public class TesouroDiretoQuoteFeedTest
{
    private static final String FILE = "\uFEFFTipo Titulo;Data Vencimento;Data Base;Taxa Compra Manha;Taxa Venda Manha;"
                    + "PU Compra Manha;PU Venda Manha;PU Base Manha\r\n" //
                    + "Tesouro IPCA+;15/05/2029;17/12/2026;7,04;7,16;4078,00;4065,02;4065,02\r\n" //
                    + "Tesouro IPCA+;15/05/2029;16/12/2026;7,08;7,20;4072,26;4059,27;4059,27\r\n" //
                    + "Tesouro IPCA+;15/05/2029;18/12/2026;7,02;;4083,98;;4068,96\r\n" //
                    + "Tesouro Selic;01/03/2029;18/12/2026;0,05;0,06;20529,33;20514,34;20514,34\r\n" //
                    + "Tesouro Selic;01/03/2029;x;0,05;0,06;1;1;1\r\n" //
                    + "Tesouro Selic;01/03/2029;17/12/2026;0,05;0,06;0;0;0\r\n";

    @Test
    public void testReadsEachTitleByDay() throws IOException
    {
        var titles = TesouroDiretoQuoteFeed.parse(FILE);

        var ipca = titles.get("tesouro ipca+ 2029-05-15");
        assertThat(ipca.name(), is("Tesouro IPCA+ 2029-05-15"));
        assertThat(ipca.prices().keySet(), contains(LocalDate.of(2026, 12, 16), LocalDate.of(2026, 12, 17),
                        LocalDate.of(2026, 12, 18)));
        assertThat(ipca.prices().get(LocalDate.of(2026, 12, 17)), comparesEqualTo(new BigDecimal("4065.02")));
        // without a sell price the base price stands in
        assertThat(ipca.prices().get(LocalDate.of(2026, 12, 18)), comparesEqualTo(new BigDecimal("4068.96")));

        // rows without a date or a price are not quotes
        assertThat(titles.get("tesouro selic 2029-03-01").prices().size(), is(1));
    }

    @Test
    public void testAFileWithoutTheColumnsIsRejected()
    {
        for (var file : new String[] { "", "Tipo Titulo;Data Base\nTesouro IPCA+;01/01/2030\n" })
        {
            try
            {
                TesouroDiretoQuoteFeed.parse(file);
                Assert.fail("expected an error for " + file);
            }
            catch (IOException expected)
            {
                // reported as a download error
            }
        }
    }

    @Test
    public void testTheTickerNamesTypeAndMaturity()
    {
        assertThat(TesouroDiretoQuoteFeed.key("Tesouro IPCA+ 2029-05-15"), is(Optional.of("tesouro ipca+ 2029-05-15")));
        assertThat(TesouroDiretoQuoteFeed.key(" tesouro ipca+ 15/05/2029 "),
                        is(Optional.of("tesouro ipca+ 2029-05-15")));
        assertThat(TesouroDiretoQuoteFeed.key("Tesouro IPCA+"), is(Optional.empty()));
        assertThat(TesouroDiretoQuoteFeed.key("2029-05-15"), is(Optional.empty()));
        assertThat(TesouroDiretoQuoteFeed.key(null), is(Optional.empty()));
    }
}
