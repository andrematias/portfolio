package name.abuchen.portfolio.online.impl;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.net.URISyntaxException;
import java.text.MessageFormat;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Comparator;
import java.util.Optional;

import org.json.simple.JSONArray;
import org.json.simple.JSONObject;
import org.json.simple.JSONValue;

import name.abuchen.portfolio.Messages;
import name.abuchen.portfolio.model.LatestSecurityPrice;
import name.abuchen.portfolio.model.Security;
import name.abuchen.portfolio.model.SecurityPrice;
import name.abuchen.portfolio.model.SecurityProperty;
import name.abuchen.portfolio.money.Values;
import name.abuchen.portfolio.online.QuoteFeed;
import name.abuchen.portfolio.online.QuoteFeedData;
import name.abuchen.portfolio.util.WebAccess;

/**
 * Prices a deposit that pays a percentage of the Brazilian CDI. The daily CDI
 * rates come from series 12 of the central bank's SGS; each business day after
 * the security's latest price multiplies that price by one plus the day's rate
 * times the percentage. The history before the latest price is left alone, so
 * the series needs one price to start from.
 */
public final class BCBCDIQuoteFeed implements QuoteFeed
{
    public static final String ID = "BCB-CDI"; //$NON-NLS-1$

    /** security feed property: percentage of the CDI paid, e.g. 100 or 110; 100 when not set */
    public static final String CDI_PERCENT = "BCB-CDI-PERCENT"; //$NON-NLS-1$

    private static final String HOST = "api.bcb.gov.br"; //$NON-NLS-1$
    private static final String PATH = "/dados/serie/bcdata.sgs.12/dados"; //$NON-NLS-1$
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy"); //$NON-NLS-1$

    /** the SGS answers at most ten years of a daily series per request */
    private static final int YEARS_PER_REQUEST = 10;

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final MathContext PRECISION = new MathContext(30, RoundingMode.HALF_UP);

    @Override
    public String getId()
    {
        return ID;
    }

    @Override
    public String getName()
    {
        return Messages.LabelBCBCDI;
    }

    @Override
    public Optional<LatestSecurityPrice> getLatestQuote(Security security)
    {
        return Optional.empty();
    }

    @Override
    public QuoteFeedData getHistoricalQuotes(Security security, boolean collectRawResponse)
    {
        var start = security.getPrices().stream().max(Comparator.comparing(SecurityPrice::getDate));
        if (start.isEmpty())
            return QuoteFeedData.withError(new IOException(
                            MessageFormat.format(Messages.MsgBCBCDIMissingStartPrice, security.getName())));

        return fetch(security, start.get().getDate(),
                        BigDecimal.valueOf(start.get().getValue(), Values.Quote.precision()), collectRawResponse);
    }

    /**
     * The last two months accrued from 1.00: the security of the preview is a
     * copy without prices, and the sample is there to check rates and percentage.
     */
    @Override
    public QuoteFeedData previewHistoricalQuotes(Security security)
    {
        return fetch(security, LocalDate.now().minusMonths(2), BigDecimal.ONE, true);
    }

    private QuoteFeedData fetch(Security security, LocalDate startDate, BigDecimal startPrice,
                    boolean collectRawResponse)
    {
        var percent = percent(security);
        if (percent.isEmpty())
            return QuoteFeedData.withError(new IOException(MessageFormat.format(Messages.MsgBCBCDIInvalidPercent,
                            security.getName(), security.getPropertyValue(SecurityProperty.Type.FEED, CDI_PERCENT)
                                            .orElse("")))); //$NON-NLS-1$

        var data = new QuoteFeedData();
        var today = LocalDate.now();
        var from = startDate.plusDays(1);
        var price = startPrice;

        while (!from.isAfter(today))
        {
            var to = from.plusYears(YEARS_PER_REQUEST).minusDays(1);
            if (to.isAfter(today))
                to = today;

            try
            {
                var body = request(from, to, collectRawResponse, data);
                price = accrue(price, percent.get(), body, data);
            }
            catch (IOException e)
            {
                data.addError(new IOException(MessageFormat.format(Messages.MsgErrorDownloadBCBCDI, security.getName(),
                                e.getMessage()), e));
                break;
            }

            from = to.plusDays(1);
        }

        return data;
    }

    /* package */ static Optional<BigDecimal> percent(Security security)
    {
        var value = security.getPropertyValue(SecurityProperty.Type.FEED, CDI_PERCENT);
        if (value.isEmpty() || value.get().isBlank())
            return Optional.of(HUNDRED);

        try
        {
            var percent = new BigDecimal(value.get().trim().replace(',', '.'));
            return percent.signum() > 0 ? Optional.of(percent) : Optional.empty();
        }
        catch (NumberFormatException e)
        {
            return Optional.empty();
        }
    }

    @SuppressWarnings("nls")
    private String request(LocalDate from, LocalDate to, boolean collectRawResponse, QuoteFeedData data)
                    throws IOException
    {
        var webaccess = new WebAccess(HOST, PATH) //
                        .addParameter("formato", "json") //
                        .addParameter("dataInicial", DATE.format(from)) //
                        .addParameter("dataFinal", DATE.format(to));

        String text;
        try
        {
            text = webaccess.get();
        }
        catch (WebAccess.WebAccessException e)
        {
            // the SGS answers 404 for a period without a business day yet
            if (e.getHttpErrorCode() != 404)
                throw e;
            text = "[]";
        }
        if (collectRawResponse)
        {
            try
            {
                data.addResponse(webaccess.getURL(), text);
            }
            catch (URISyntaxException e)
            {
                throw new IOException(e);
            }
        }
        return text;
    }

    /**
     * Adds a price for every rate in the response, in date order, and returns
     * the last one to continue from. Rates are percent per day.
     */
    /* package */ static BigDecimal accrue(BigDecimal start, BigDecimal percent, String body, QuoteFeedData data)
                    throws IOException
    {
        if (!(JSONValue.parse(body) instanceof JSONArray rates))
            throw new IOException(body.length() > 200 ? body.substring(0, 200) : body);

        var share = percent.divide(HUNDRED, PRECISION);
        var price = start;
        var lastDate = LocalDate.MIN;

        for (Object item : rates)
        {
            if (!(item instanceof JSONObject rate))
                throw new IOException(String.valueOf(item));

            LocalDate date;
            BigDecimal value;
            try
            {
                date = LocalDate.parse(String.valueOf(rate.get("data")), DATE); //$NON-NLS-1$
                value = new BigDecimal(String.valueOf(rate.get("valor"))); //$NON-NLS-1$
            }
            catch (DateTimeParseException | NumberFormatException e)
            {
                throw new IOException(rate.toJSONString(), e);
            }

            if (!date.isAfter(lastDate))
                throw new IOException(rate.toJSONString());
            lastDate = date;

            var factor = BigDecimal.ONE.add(value.divide(HUNDRED, PRECISION).multiply(share, PRECISION));
            price = price.multiply(factor, PRECISION);

            var quote = new LatestSecurityPrice();
            quote.setDate(date);
            quote.setValue(price.setScale(Values.Quote.precision(), RoundingMode.HALF_UP).unscaledValue()
                            .longValueExact());
            quote.setHigh(LatestSecurityPrice.NOT_AVAILABLE);
            quote.setLow(LatestSecurityPrice.NOT_AVAILABLE);
            quote.setVolume(LatestSecurityPrice.NOT_AVAILABLE);
            data.addPrice(quote);
        }

        return price;
    }
}
