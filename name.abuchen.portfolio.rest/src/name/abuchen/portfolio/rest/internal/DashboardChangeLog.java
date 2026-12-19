package name.abuchen.portfolio.rest.internal;

import java.text.MessageFormat;
import java.util.List;

import name.abuchen.portfolio.PortfolioLog;
import name.abuchen.portfolio.rest.Messages;

/** Tells the desktop user in the Error Log view which dashboards the REST API created or deleted. */
public final class DashboardChangeLog
{
    private DashboardChangeLog()
    {
    }

    public static void recordCreation(String fileLabel, String dashboardName)
    {
        PortfolioLog.info(MessageFormat.format(Messages.MsgApiDashboardCreated, dashboardName, fileLabel), List.of());
    }

    public static void recordDeletion(String fileLabel, String dashboardName)
    {
        PortfolioLog.info(MessageFormat.format(Messages.MsgApiDashboardDeleted, dashboardName, fileLabel), List.of());
    }

    public static void recordUpdate(String fileLabel, String dashboardName)
    {
        PortfolioLog.info(MessageFormat.format(Messages.MsgApiDashboardUpdated, dashboardName, fileLabel), List.of());
    }
}
