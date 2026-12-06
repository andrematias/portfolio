package name.abuchen.portfolio.ui.views.dashboard;

import java.util.List;

import org.eclipse.jface.action.IMenuManager;

public interface WidgetConfig
{
    void menuAboutToShow(IMenuManager manager);

    String getLabel();

    /** the configuration entries this setting stores; empty if it keeps none on the widget */
    List<WidgetSetting> getSettings();
}
