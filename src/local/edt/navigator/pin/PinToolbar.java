package local.edt.navigator.pin;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;

import org.eclipse.swt.SWT;
import org.eclipse.swt.graphics.Image;
import org.eclipse.swt.graphics.Rectangle;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Menu;
import org.eclipse.swt.widgets.MenuItem;
import org.eclipse.swt.widgets.ToolBar;
import org.eclipse.swt.widgets.ToolItem;
import org.eclipse.ui.IPartListener2;
import org.eclipse.ui.IWorkbenchPartReference;
import org.eclipse.ui.IWorkbenchWindow;
import org.eclipse.ui.PlatformUI;
import org.eclipse.ui.menus.WorkbenchWindowControlContribution;

public final class PinToolbar extends WorkbenchWindowControlContribution {
    @Override
    protected Control createControl(Composite parent) {
        IWorkbenchWindow window = getWorkbenchWindow();
        if (window == null) {
            window = PlatformUI.getWorkbench().getActiveWorkbenchWindow();
        }
        return new Toolbar(parent, window).control;
    }

    private static final class Toolbar implements IPartListener2 {
        private record MenuPin(PinStore.Pin pin, String label) {}

        private final IWorkbenchWindow window;
        private final ToolBar control;
        private final ToolItem button;
        private final Image normal;
        private final Image active;
        private final Runnable change = this::update;
        private NavigatorPins navigator;
        private Menu menu;

        private Toolbar(Composite parent, IWorkbenchWindow window) {
            this.window = window;
            control = new ToolBar(parent, SWT.FLAT | SWT.HORIZONTAL);
            normal = NavigatorPins.image("pin.png").createImage();
            active = NavigatorPins.image("pin-active.png").createImage();
            button = new ToolItem(control, SWT.DROP_DOWN);
            control.addListener(SWT.MouseEnter, event -> bind());
            button.addListener(SWT.Selection, event -> {
                bind();
                if (navigator == null) {
                    return;
                }
                if (event.detail == SWT.ARROW) {
                    showMenu();
                } else {
                    navigator.toggle();
                }
            });
            control.addDisposeListener(event -> dispose());
            if (window != null) {
                window.getPartService().addPartListener(this);
            }
            update();
            control.getDisplay().asyncExec(this::bind);
        }

        @Override
        public void partVisible(IWorkbenchPartReference part) {
            if (NavigatorPins.VIEW_ID.equals(part.getId()) && !control.isDisposed()) {
                control.getDisplay().asyncExec(this::bind);
            }
        }

        private void bind() {
            if (control.isDisposed()) {
                return;
            }
            NavigatorPins current = NavigatorPins.find(window);
            if (current != navigator) {
                if (navigator != null) {
                    navigator.pins.removeListener(change);
                    navigator.removeModeListener(change);
                }
                navigator = current;
                if (navigator != null) {
                    navigator.pins.addListener(change);
                    navigator.addModeListener(change);
                }
            }
            update();
        }

        private void update() {
            if (control.isDisposed()) {
                return;
            }
            boolean filtered = navigator != null && !navigator.viewer.getControl().isDisposed()
                    && navigator.isFiltered();
            button.setImage(filtered ? active : normal);
            button.setText(Integer.toString(navigator == null ? 0 : navigator.pins.size()));
            button.setToolTipText(filtered ? "Показать все объекты. Стрелка открывает список закреплений."
                    : "Показать только закреплённые. Стрелка открывает список закреплений.");
            control.requestLayout();
        }

        private void showMenu() {
            if (menu != null && !menu.isDisposed()) {
                menu.dispose();
            }
            menu = new Menu(control.getShell(), SWT.POP_UP);
            NavigatorPins current = navigator;
            Map<String, List<MenuPin>> projects = new TreeMap<>();
            for (PinStore.Pin pin : current.pins.all()) {
                projects.computeIfAbsent(pin.project(), project -> new ArrayList<>())
                        .add(new MenuPin(pin, current.currentLabel(pin)));
            }
            if (projects.isEmpty()) {
                MenuItem empty = new MenuItem(menu, SWT.PUSH);
                empty.setText("Нет закреплённых объектов");
                empty.setEnabled(false);
            } else {
                for (List<MenuPin> project : projects.values()) {
                    project.sort(Comparator.comparing(MenuPin::label, String.CASE_INSENSITIVE_ORDER));
                }
                addProjectItems(menu, projects, current::open);
                new MenuItem(menu, SWT.SEPARATOR);
                addProjectItems(submenu("Открепить объект…"), projects, pin -> current.change(List.of(pin), false));
                addProjectItems(submenu("Закрепить в других проектах…"), projects, current::pinInOtherProjects);
                MenuItem clear = new MenuItem(menu, SWT.PUSH);
                clear.setText("Открепить все");
                clear.addListener(SWT.Selection, event -> current.clearPins());
            }
            Rectangle bounds = button.getBounds();
            menu.setLocation(control.toDisplay(bounds.x, bounds.y + bounds.height));
            menu.setVisible(true);
        }

        private Menu submenu(String title) {
            MenuItem item = new MenuItem(menu, SWT.CASCADE);
            item.setText(title);
            Menu result = new Menu(item);
            item.setMenu(result);
            return result;
        }

        private static void addProjectItems(Menu target, Map<String, List<MenuPin>> projects,
                Consumer<PinStore.Pin> action) {
            for (Map.Entry<String, List<MenuPin>> project : projects.entrySet()) {
                if (target.getItemCount() > 0) {
                    new MenuItem(target, SWT.SEPARATOR);
                }
                MenuItem header = new MenuItem(target, SWT.PUSH);
                header.setText(menuText(project.getKey()));
                header.setEnabled(false);
                for (MenuPin pin : project.getValue()) {
                    MenuItem item = new MenuItem(target, SWT.PUSH);
                    item.setText(menuText(pin.label()));
                    item.addListener(SWT.Selection, event -> action.accept(pin.pin()));
                }
            }
        }

        private static String menuText(String label) {
            return label.replace("&", "&&");
        }

        private void dispose() {
            if (window != null) {
                window.getPartService().removePartListener(this);
            }
            if (navigator != null) {
                navigator.pins.removeListener(change);
                navigator.removeModeListener(change);
            }
            if (menu != null && !menu.isDisposed()) {
                menu.dispose();
            }
            normal.dispose();
            active.dispose();
        }
    }
}
