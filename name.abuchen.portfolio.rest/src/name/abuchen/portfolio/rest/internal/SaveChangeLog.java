package name.abuchen.portfolio.rest.internal;

import java.text.MessageFormat;
import java.util.List;

import name.abuchen.portfolio.PortfolioLog;
import name.abuchen.portfolio.rest.Messages;

/** Tells the desktop user in the Error Log view that the REST API saved a file. */
public final class SaveChangeLog
{
    private SaveChangeLog()
    {
    }

    public static void record(String fileLabel)
    {
        PortfolioLog.info(MessageFormat.format(Messages.MsgApiFileSaved, fileLabel), List.of());
    }
}
