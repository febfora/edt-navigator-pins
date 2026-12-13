package local.edt.navigator.pin;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

import org.eclipse.core.resources.IProject;
import org.eclipse.core.resources.ResourcesPlugin;
import org.eclipse.core.runtime.preferences.IEclipsePreferences;
import org.eclipse.core.runtime.preferences.InstanceScope;
import org.eclipse.jface.action.IAction;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.jface.resource.ImageDescriptor;
import org.eclipse.jface.viewers.ArrayContentProvider;
import org.eclipse.jface.viewers.ILabelProvider;
import org.eclipse.jface.viewers.ITreeContentProvider;
import org.eclipse.jface.viewers.ITreePathContentProvider;
import org.eclipse.jface.viewers.ITreeSelection;
import org.eclipse.jface.viewers.LabelProvider;
import org.eclipse.jface.viewers.TreePath;
import org.eclipse.jface.viewers.TreeSelection;
import org.eclipse.jface.viewers.Viewer;
import org.eclipse.jface.viewers.ViewerFilter;
import org.eclipse.jface.window.Window;
import org.eclipse.swt.SWT;
import org.eclipse.swt.custom.StyledText;
import org.eclipse.swt.events.ModifyListener;
import org.eclipse.swt.graphics.Image;
import org.eclipse.swt.graphics.Rectangle;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Event;
import org.eclipse.swt.widgets.TreeItem;
import org.eclipse.ui.IWorkbenchWindow;
import org.eclipse.ui.IWorkingSet;
import org.eclipse.ui.dialogs.ListSelectionDialog;
import org.eclipse.ui.navigator.CommonNavigator;
import org.eclipse.ui.navigator.CommonViewer;
import org.eclipse.ui.navigator.INavigatorFilterService;
import org.osgi.service.prefs.BackingStoreException;

import com._1c.g5.v8.dt.metadata.mdclass.Configuration;
import com._1c.g5.v8.dt.metadata.mdclass.MdObject;

final class NavigatorPins extends ViewerFilter {
    record MatchStep(String type, String name) {
        boolean matches(MatchStep candidate) {
            return type.equals(candidate.type)
                    && (name == null || name.equalsIgnoreCase(candidate.name));
        }
    }

    private record Match(PinStore.Pin pin, String location) {}

    static final String VIEW_ID = "com._1c.g5.v8.dt.ui2.navigator";
    private static final String CONTROL_KEY = NavigatorPins.class.getName();
    private static final String EDT_FILTER_PACKAGE = "com._1c.g5.v8.dt.internal.navigator.ui.filters.";
    private static final String SEARCH = EDT_FILTER_PACKAGE + "NavigatorSearchFilter";
    private static final String SUBSYSTEMS = EDT_FILTER_PACKAGE + "NavigatorSubsystemsFilter";
    private final NavigationMode mode;
    private final List<Runnable> modeListeners = new ArrayList<>();
    private static final int MARKER_GAP = 3;
    private static PinStore workspacePins;

    final CommonViewer viewer;
    final PinStore pins;
    private final CommonNavigator navigator;

    private NavigatorPins(CommonNavigator navigator, PinStore pins) {
        this.navigator = navigator;
        this.viewer = navigator.getCommonViewer();
        this.pins = pins;

        StyledText search = searchBox();
        mode = createMode(search);
        var display = viewer.getTree().getDisplay();
        var preferences = InstanceScope.INSTANCE.getNode("org.eclipse.ui.navigator");
        IEclipsePreferences.IPreferenceChangeListener filterChange = event -> {
            if (event.getKey().equals(VIEW_ID + ".filterActivation") && !display.isDisposed()) {
                display.asyncExec(mode::filtersChanged);
            }
        };
        preferences.addPreferenceChangeListener(filterChange);
        ModifyListener edit = event -> mode.searchChanged();
        if (search != null) {
            search.addModifyListener(edit);
            mode.searchChanged();
            display.asyncExec(mode::filtersChanged);
        }

        Image marker = image("pin.png").createImage();
        Runnable changes = this::refresh;
        pins.addListener(changes);
        viewer.getTree().addListener(SWT.MeasureItem, event -> {
            if (isPinnedItem(event)) {
                event.width += MARKER_GAP + marker.getBounds().width;
            }
        });
        viewer.getTree().addListener(SWT.PaintItem, event -> paintPin(event, marker));
        viewer.getTree().addDisposeListener(event -> {
            pins.removeListener(changes);
            preferences.removePreferenceChangeListener(filterChange);
            if (search != null && !search.isDisposed()) {
                search.removeModifyListener(edit);
            }
            marker.dispose();
        });
        viewer.getTree().redraw();
    }

    static ImageDescriptor image(String name) {
        return ImageDescriptor.createFromURL(NavigatorPins.class.getResource("/icons/" + name));
    }

    static NavigatorPins find(IWorkbenchWindow window) {
        if (window == null || window.getActivePage() == null
                || !(window.getActivePage().findView(VIEW_ID) instanceof CommonNavigator view)) {
            return null;
        }
        CommonViewer viewer = view.getCommonViewer();
        if (viewer == null || viewer.getControl().isDisposed()) {
            return null;
        }
        if (viewer.getControl().getData(CONTROL_KEY) instanceof NavigatorPins navigator) {
            return navigator;
        }
        try {
            if (workspacePins == null) {
                workspacePins = PinStore.open();
            }
        } catch (BackingStoreException ex) {
            MessageDialog.openError(window.getShell(), "Закрепления", "Не удалось прочитать закрепления.");
            return null;
        }
        NavigatorPins navigator = new NavigatorPins(view, workspacePins);
        viewer.getControl().setData(CONTROL_KEY, navigator);
        return navigator;
    }

    boolean isFiltered() {
        return Arrays.asList(viewer.getFilters()).contains(this);
    }

    private boolean checkEdtFilters(String title) {
        INavigatorFilterService filters = viewer.getNavigatorContentService().getFilterService();
        if (filters.isActive(SEARCH)
                || filters.isActive(SUBSYSTEMS)) {
            MessageDialog.openInformation(viewer.getControl().getShell(), title,
                    "Очистите поиск и отключите отбор по подсистемам в навигаторе EDT, затем повторите действие."
                    + " Эти отборы могут скрывать закреплённые объекты, их формы и реквизиты.");
            return false;
        }
        return true;
    }

    private StyledText searchBox() {
        for (var parent = viewer.getTree().getParent(); parent != null && parent != navigator.getSite().getShell();
                parent = parent.getParent()) {
            for (Control child : parent.getChildren()) {
                if (child instanceof StyledText text && child.getClass().getName()
                        .equals("com._1c.g5.v8.dt.common.ui.controls.search.SearchBox")) {
                    return text;
                }
            }
        }
        return null;
    }

    void addModeListener(Runnable listener) {
        modeListeners.add(listener);
    }

    void removeModeListener(Runnable listener) {
        modeListeners.remove(listener);
    }

    private NavigationMode createMode(StyledText search) {
        var filters = viewer.getNavigatorContentService().getFilterService();
        var tree = viewer.getTree();
        return new NavigationMode() {
            @Override boolean disposed() { return tree.isDisposed() || (search != null && search.isDisposed()); }
            @Override boolean hasQuery() { return search != null && !search.getText().isEmpty(); }
            @Override boolean searchActive() { return filters.isActive(SEARCH); }
            @Override boolean subsystemActive() { return filters.isActive(SUBSYSTEMS); }
            @Override boolean busy() { return !tree.getEnabled(); }
            @Override void later(int delay, Runnable task) { tree.getDisplay().timerExec(delay, task); }
            @Override void clearSearch() { search.setText(""); }
            @Override void resetSubsystems() { deactivate(SUBSYSTEMS); }
            @Override void resetStaleSearch() {
                if (search != null) {
                    deactivate(SEARCH);
                    viewer.refresh();
                }
            }
            @Override void displayPins(boolean show) {
                if (show) {
                    showPins();
                } else if (isFiltered()) {
                    viewer.removeFilter(NavigatorPins.this);
                }
                List.copyOf(modeListeners).forEach(Runnable::run);
            }
            @Override void reportFailure() {
                MessageDialog.openInformation(tree.getShell(), "Закрепления",
                        "EDT не завершила обновление дерева. Повторите переход после завершения поиска.");
            }
        };
    }

    private void deactivate(String id) {
        // Use the same removal path as EDT so other navigator filters stay intact.
        try {
            var deactivate = navigator.getClass().getClassLoader()
                    .loadClass("com._1c.g5.v8.dt.navigator.util.NavigatorUtil")
                    .getMethod("deactivateFilter", CommonNavigator.class, String.class);
            if (SUBSYSTEMS.equals(id)) {
                var filters = viewer.getNavigatorContentService().getFilterService();
                for (ViewerFilter filter : filters.getVisibleFilters(true)) {
                    if (filter.getClass().getName().equals(id)) {
                        filter.getClass().getMethod("deactivate").invoke(filter);
                        break;
                    }
                }
            }
            deactivate.invoke(null, navigator, id);
        } catch (ReflectiveOperationException | LinkageError ex) {
            // Fall back to the Eclipse filter service when EDT changes its utility API.
            var filters = viewer.getNavigatorContentService().getFilterService();
            if (filters.isActive(id)) {
                String[] remaining = Arrays.stream(filters.getVisibleFilterDescriptors())
                        .map(descriptor -> descriptor.getId())
                        .filter(key -> !key.equals(id) && filters.isActive(key))
                        .toArray(String[]::new);
                filters.activateFilterIdsAndUpdateViewer(remaining);
            }
        }
    }

    void toggle() {
        if (isFiltered()) {
            mode.showAll();
        } else if (pins.size() > 0) {
            mode.navigate(mode::showPinned);
        } else {
            MessageDialog.openInformation(viewer.getControl().getShell(), "Закрепления",
                    "Выделите нужные объекты и выберите в контекстном меню «Закрепить».");
        }
    }

    private void showPins() {
        if (pins.size() > 0 && !isFiltered()) {
            viewer.addFilter(this);
            for (PinStore.Pin pin : pins.all()) {
                TreePath path = resolve(pin);
                if (path != null) {
                    viewer.setExpandedState(path.getParentPath(), true);
                }
            }
        }
    }

    List<PinStore.Pin> selectedPins() {
        if (!(viewer.getSelection() instanceof ITreeSelection selection)) {
            return List.of();
        }
        List<PinStore.Pin> selected = new ArrayList<>();
        for (TreePath path : selection.getPaths()) {
            if (!(path.getLastSegment() instanceof MdObject)) {
                return List.of();
            }
            List<String> key = pathKey(path);
            if (key.size() < 2) {
                return List.of();
            }
            selected.add(new PinStore.Pin(key, menuLabel(path)));
        }
        return selected;
    }

    void change(List<PinStore.Pin> selected, boolean add) {
        try {
            pins.change(selected, add);
        } catch (BackingStoreException ex) {
            MessageDialog.openError(viewer.getControl().getShell(), "Закрепления",
                    "Не удалось сохранить изменения. Проверьте доступ к рабочей области EDT.");
        }
    }

    void clearPins() {
        List<PinStore.Pin> current = pins.all();
        if (!current.isEmpty() && MessageDialog.openQuestion(viewer.getControl().getShell(),
                "Открепить все объекты", "Снять все закрепления во всех проектах? Объектов: " + current.size() + ".")) {
            change(current, false);
        }
    }

    void pinInOtherProjects(PinStore.Pin sourcePin) {
        if (!checkEdtFilters("Поиск в других проектах")) {
            return;
        }
        TreePath source = resolve(sourcePin);
        if (source == null || !(viewer.getContentProvider() instanceof ITreeContentProvider content)) {
            MessageDialog.openInformation(viewer.getControl().getShell(), "Поиск в других проектах",
                    "Исходный объект недоступен. Откройте его проект и сделайте объект видимым в навигаторе.");
            return;
        }

        List<MatchStep> signature = new ArrayList<>();
        for (int index = projectIndex(source) + 1; index < source.getSegmentCount(); index++) {
            Object segment = source.getSegment(index);
            MatchStep step = matchStep(segment);
            if (segment instanceof Configuration && index < source.getSegmentCount() - 1) {
                step = new MatchStep(step.type(), null);
            }
            signature.add(step);
        }
        Map<List<String>, Match> matches = new LinkedHashMap<>();
        Object[] roots = content.getElements(viewer.getInput());
        for (IProject project : ResourcesPlugin.getWorkspace().getRoot().getProjects()) {
            if (project.isOpen() && !project.getName().equals(sourcePin.project())) {
                TreePath projectPath = findProject(content, TreePath.EMPTY, roots, project.getName());
                if (projectPath == null) {
                    projectPath = TreePath.EMPTY.createChildPath(project);
                }
                for (TreePath path : search(projectPath, signature, candidate -> children(content, candidate),
                        this::matchStep)) {
                    List<String> key = pathKey(path);
                    PinStore.Pin pin = new PinStore.Pin(key, menuLabel(path));
                    List<String> labels = new ArrayList<>();
                    labels.add(pin.project());
                    for (int index = projectIndex(path) + 1; index < path.getSegmentCount(); index++) {
                        labels.add(label(path.getSegment(index)));
                    }
                    matches.putIfAbsent(List.of(pin.project(), key.get(key.size() - 1)),
                            new Match(pin, String.join(" / ", labels)));
                }
            }
        }

        if (matches.isEmpty()) {
            MessageDialog.openInformation(viewer.getControl().getShell(), "Поиск в других проектах",
                    "В других открытых проектах совпадений не найдено.");
            return;
        }
        List<Match> choices = matches.values().stream()
                .sorted(Comparator.comparing(Match::location, String.CASE_INSENSITIVE_ORDER))
                .toList();
        ListSelectionDialog dialog = ListSelectionDialog.of(choices)
                .contentProvider(ArrayContentProvider.getInstance())
                .labelProvider(new LabelProvider() {
                    @Override
                    public String getText(Object element) {
                        Match match = (Match) element;
                        return match.location() + (pins.contains(match.pin()) ? " (уже закреплён)" : "");
                    }
                })
                .title("Закрепить в других проектах")
                .message("Выберите совпадения для закрепления.")
                .okButtonText("Закрепить")
                .create(viewer.getControl().getShell());
        if (dialog.open() == Window.OK) {
            List<PinStore.Pin> selected = new ArrayList<>();
            for (Object result : dialog.getResult()) {
                selected.add(((Match) result).pin());
            }
            change(selected, true);
        }
    }

    static List<TreePath> search(TreePath root, List<MatchStep> signature,
            Function<TreePath, Object[]> children, Function<Object, MatchStep> describe) {
        List<TreePath> paths = List.of(root);
        for (MatchStep step : signature) {
            List<TreePath> next = new ArrayList<>();
            for (TreePath parent : paths) {
                for (Object child : children.apply(parent)) {
                    if (step.matches(describe.apply(child))) {
                        next.add(parent.createChildPath(child));
                    }
                }
            }
            paths = next;
        }
        return paths;
    }

    private MatchStep matchStep(Object element) {
        if (element instanceof MdObject object) {
            return new MatchStep(object.eClass().getName(), object.getName());
        }
        return new MatchStep(element.getClass().getName(), label(element));
    }

    void open(PinStore.Pin pin) {
        mode.navigate(() -> openVisible(pin));
    }

    private void openVisible(PinStore.Pin pin) {
        TreePath path = resolve(pin);
        if (path != null) {
            viewer.refresh(path.getLastSegment());
            TreeSelection selection = new TreeSelection(path, viewer.getComparer());
            viewer.setSelection(selection, true);
            if (viewer.getSelection().equals(selection)) {
                IAction open = navigator.getViewSite().getActionBars()
                        .getGlobalActionHandler("org.eclipse.ui.navigator.Open");
                if (open != null && open.isEnabled()) {
                    open.run();
                }
                return;
            }
        }
        if (checkEdtFilters("Закрепление недоступно")
                && MessageDialog.openQuestion(viewer.getControl().getShell(), "Закрепление недоступно",
                "Объект не найден в текущем дереве. Открепить его?")) {
            change(List.of(pin), false);
        }
    }

    String currentLabel(PinStore.Pin pin) {
        TreePath path = resolve(pin);
        return path == null ? pin.label() : menuLabel(path);
    }

    private String menuLabel(TreePath path) {
        Object object = path.getLastSegment();
        Object parent = path.getParentPath().getLastSegment();
        return parent instanceof IProject ? label(object) : label(parent) + " / " + label(object);
    }

    private void refresh() {
        if (pins.size() == 0) {
            mode.showAll();
        } else if (isFiltered()) {
            viewer.refresh();
        } else {
            viewer.getTree().redraw();
        }
    }

    @Override
    public Object[] filter(Viewer source, TreePath parent, Object[] children) {
        String project = projectOf(parent);
        if (project == null || pins.inProject(project).isEmpty()) {
            return children;
        }
        List<PinStore.Pin> projectPins = pins.inProject(project);
        List<String> prefix = pathKey(parent);
        for (PinStore.Pin pin : projectPins) {
            if (startsWith(prefix, pin.path())) {
                return children;
            }
        }
        List<Object> visible = new ArrayList<>();
        for (Object child : children) {
            List<String> childPath = new ArrayList<>(prefix);
            childPath.add(elementKey(child));
            if (onPinnedBranch(childPath, projectPins)) {
                visible.add(child);
            }
        }
        return visible.toArray();
    }

    @Override
    public Object[] filter(Viewer source, Object parent, Object[] children) {
        if (parent instanceof TreePath path) {
            return filter(source, path, children);
        }
        TreePath path = pathOf(parent);
        return path == null ? children : filter(source, path, children);
    }

    @Override
    public boolean select(Viewer source, Object parent, Object element) {
        return filter(source, parent, new Object[] { element }).length != 0;
    }

    static boolean onPinnedBranch(List<String> path, List<PinStore.Pin> pins) {
        for (PinStore.Pin pin : pins) {
            if (startsWith(pin.path(), path) || startsWith(path, pin.path())) {
                return true;
            }
        }
        return false;
    }

    private static boolean startsWith(List<String> path, List<String> prefix) {
        return path.size() >= prefix.size() && path.subList(0, prefix.size()).equals(prefix);
    }

    private void paintPin(Event event, Image marker) {
        if (isPinnedItem(event)) {
            TreeItem item = (TreeItem) event.item;
            Rectangle text = item.getTextBounds(0);
            Rectangle image = marker.getBounds();
            int y = event.y + Math.max(0, (event.height - image.height) / 2);
            event.gc.drawImage(marker, text.x + event.gc.textExtent(item.getText()).x + MARKER_GAP, y);
        }
    }

    private boolean isPinnedItem(Event event) {
        if (event.index != 0 || !(event.item instanceof TreeItem item)
                || !(item.getData() instanceof MdObject object)) {
            return false;
        }
        TreeItem root = item.getParentItem();
        while (root != null && !(root.getData() instanceof IProject)) {
            root = root.getParentItem();
        }
        return root != null && root.getData() instanceof IProject project
                && pins.containsTarget(project.getName(), elementKey(object));
    }

    private TreePath resolve(PinStore.Pin pin) {
        if (!(viewer.getContentProvider() instanceof ITreeContentProvider content)
                || viewer.getInput() == null) {
            return null;
        }
        TreePath path = findProject(content, TreePath.EMPTY, content.getElements(viewer.getInput()), pin.project());
        for (int index = 1; path != null && index < pin.path().size(); index++) {
            TreePath next = null;
            for (Object child : children(content, path)) {
                if (pin.path().get(index).equals(elementKey(child))) {
                    next = path.createChildPath(child);
                    break;
                }
            }
            path = next;
        }
        return path;
    }

    private TreePath findProject(ITreeContentProvider content, TreePath parent, Object[] children, String name) {
        for (Object child : children) {
            TreePath path = parent.createChildPath(child);
            if (child instanceof IProject project && project.getName().equals(name)) {
                return path;
            }
            if (child instanceof IWorkingSet) {
                TreePath nested = findProject(content, path, children(content, path), name);
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }

    private static Object[] children(ITreeContentProvider content, TreePath path) {
        return content instanceof ITreePathContentProvider paths
                ? paths.getChildren(path) : content.getChildren(path.getLastSegment());
    }

    private TreePath pathOf(Object object) {
        if (object == null || object.equals(viewer.getInput())) {
            return null;
        }
        if (object instanceof IProject) {
            return TreePath.EMPTY.createChildPath(object);
        }
        if (viewer.getContentProvider() instanceof ITreePathContentProvider paths) {
            for (TreePath parent : paths.getParents(object)) {
                if (projectOf(parent) != null) {
                    return parent.createChildPath(object);
                }
            }
        }
        return null;
    }

    private static int projectIndex(TreePath path) {
        if (path != null) {
            for (int index = 0; index < path.getSegmentCount(); index++) {
                if (path.getSegment(index) instanceof IProject) {
                    return index;
                }
            }
        }
        return -1;
    }

    private String projectOf(TreePath path) {
        int index = projectIndex(path);
        return index < 0 ? null : ((IProject) path.getSegment(index)).getName();
    }

    private List<String> pathKey(TreePath path) {
        List<String> keys = new ArrayList<>();
        for (int index = 0; index < path.getSegmentCount(); index++) {
            Object segment = path.getSegment(index);
            if (keys.isEmpty() && segment instanceof IProject project) {
                keys.add(project.getName());
            } else if (!keys.isEmpty()) {
                keys.add(elementKey(segment));
            }
        }
        return keys;
    }

    private String elementKey(Object element) {
        if (element instanceof MdObject object) {
            UUID uuid = object.getUuid();
            return object.eClass().getName() + ":" + (uuid == null ? object.getName() : uuid);
        }
        return element.getClass().getName() + ":" + label(element);
    }

    private String label(Object element) {
        if (viewer.getLabelProvider() instanceof ILabelProvider labels) {
            String text = labels.getText(element);
            if (text != null && !text.isBlank()) {
                return text;
            }
        }
        return element instanceof MdObject object ? object.getName() : element.getClass().getSimpleName();
    }
}
