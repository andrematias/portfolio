package name.abuchen.portfolio.rest.internal;

import java.text.MessageFormat;
import java.util.List;

import name.abuchen.portfolio.PortfolioLog;
import name.abuchen.portfolio.rest.Messages;

/** Tells the desktop user in the Error Log view which instruments and accounts the REST API created. */
public final class EntityChangeLog
{
    private EntityChangeLog()
    {
    }

    public static void recordCreation(String fileLabel, String name)
    {
        PortfolioLog.info(MessageFormat.format(Messages.MsgApiEntityCreated, name, fileLabel), List.of());
    }
}
