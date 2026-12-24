package net.ledok.deathshelperld.client.gui;

import net.ledok.deathshelperld.DeathsHelperLd;
import net.ledok.deathshelperld.client.DeathsHelperConfig;
import net.ledok.deathshelperld.client.RemoteDeathLogStorage;
import net.ledok.deathshelperld.death_info.DeathInfo;
import net.ledok.deathshelperld.death_info.ItemListProperty;
import net.ledok.deathshelperld.death_info.properties.ExtraItemsProperty;
import net.ledok.deathshelperld.death_info.properties.CoordinatesProperty;
import net.ledok.deathshelperld.death_info.properties.StringProperty;
import net.ledok.deathshelperld.storage.DeathLogStorage;
import net.ledok.vectorlib.client.canvas.Animation;
import net.ledok.vectorlib.client.canvas.CanvasGroup;
import net.ledok.vectorlib.client.canvas.CanvasNode;
import net.ledok.vectorlib.client.canvas.CanvasRenderContext;
import net.ledok.vectorlib.client.canvas.Colors;
import net.ledok.vectorlib.client.canvas.Easing;
import net.ledok.vectorlib.client.canvas.Icons;
import net.ledok.vectorlib.client.canvas.ImageNode;
import net.ledok.vectorlib.client.canvas.Interactive;
import net.ledok.vectorlib.client.canvas.ItemStackNode;
import net.ledok.vectorlib.client.canvas.Rect;
import net.ledok.vectorlib.client.canvas.ShapeNode;
import net.ledok.vectorlib.client.canvas.Shapes;
import net.ledok.vectorlib.client.canvas.TextNode;
import net.ledok.vectorlib.client.canvas.Theme;
import net.ledok.vectorlib.client.canvas.VectorCanvas;
import net.ledok.vectorlib.client.canvas.layout.Align;
import net.ledok.vectorlib.client.canvas.layout.Flex;
import net.ledok.vectorlib.client.canvas.layout.Insets;
import net.ledok.vectorlib.client.canvas.layout.Justify;
import net.ledok.vectorlib.client.canvas.layout.Sizing;
import net.ledok.vectorlib.client.canvas.widget.Button;
import net.ledok.vectorlib.client.canvas.widget.ContextMenu;
import net.ledok.vectorlib.client.canvas.widget.Label;
import net.ledok.vectorlib.client.canvas.widget.Modal;
import net.ledok.vectorlib.client.canvas.widget.ScrollPanel;
import net.ledok.vectorlib.client.canvas.widget.SplitView;
import net.ledok.vectorlib.client.canvas.widget.TextField;
import net.ledok.vectorlib.client.canvas.widget.Toast;
import net.ledok.vectorlib.client.canvas.widget.UiSounds;
import net.ledok.vectorlib.client.canvas.widget.VirtualList;
import net.ledok.vectorlib.client.presentation.CanvasScreen;
import net.ledok.vectorlib.client.presentation.Placement;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The death browser: the log on the left, the selected death on the right. Rows, the selection and every action
 * work with indices into {@link DeathLogStorage#getDeathInfoList()} and look the entry up when they run —
 * a remote entry's object is replaced when the server sends its complete version.
 */
public class DeathLogScreen extends CanvasScreen {

    private static final ResourceLocation INVENTORY_OVERLAY = DeathsHelperLd.id("textures/gui/inventory_overlay.png");
    private static final float ROW_HEIGHT = 30, ROW_SLIDE = 4, ACTION_HEIGHT = 14, SLOT = 18;

    private final @Nullable Screen parent;
    private final DeathLogStorage storage;
    private final @Nullable Component restoreBlockedReason;
    private final boolean canDelete;

    private final SplitView root;
    private final Label titleLabel;
    private final Label subtitleLabel;
    private final VirtualList<Integer> deathList;
    private final TextField searchField;
    private final ScrollPanel detailScroll;

    private String query = "";
    /** The list indices shown, in display order. */
    private List<Integer> visible = List.of();
    private int selectedIndex = -1;
    private int knownSize = -1;
    private float detailWidth = -1, detailHeight = -1;
    /** Stacks drawn per item list (every slot is a node drawn each frame, and a backpack can hold a thousand). */
    private static final int MAX_LISTED_ITEMS = 270;

    /** Fingerprints of partial entries whose complete version has been asked for. */
    private final Set<Integer> requested = new HashSet<>();

    /** @param restoreBlockedReason null when restoring is possible, else why not (shown on the disabled Restore actions) */
    public DeathLogScreen(@Nullable Screen parent, DeathLogStorage storage, @Nullable Component restoreBlockedReason, boolean canDelete) {
        super(Component.translatable("deathshelper_ld.death_list_title", storage.getDeathInfoList().size()),
                VectorCanvas.create(480, 270), Placement.Screen.center());
        this.parent = parent;
        this.storage = storage;
        this.restoreBlockedReason = restoreBlockedReason;
        this.canDelete = canDelete;

        fillWindow();
        canvas.theme(DeathsHelperTheme.THEME);
        Theme t = canvas.theme();

        root = canvas.add(SplitView.row().ratio(0.4f).min(150, 236).divider(8).remember("deathshelper_ld:screen/split"));
        root.sizing(Sizing.fill(), Sizing.fill());
        root.padding(15);

        // -- the log

        Flex listPane = root.first();
        listPane.backgroundFill(t.surface());

        Flex header = listPane.item(Flex.row().gap(4).padding(Insets.of(5)).alignItems(Align.CENTER).backgroundFill(t.surfaceAlt()));
        header.sizing(Sizing.fill(), Sizing.content());
        // as wide as the gear button, so the titles stay centered over the list
        header.item(new CanvasGroup()).sizing(Sizing.fixed(14), Sizing.fixed(14));
        Flex titles = header.item(Flex.column().gap(2).alignItems(Align.CENTER));
        titles.sizing(Sizing.expand(), Sizing.content());
        titleLabel = titles.item(new Label(100, Component.empty()).align(TextNode.Align.CENTER).color(t.ink()).tooltipWhenCut(true));
        titleLabel.sizing(Sizing.fill(), Sizing.content());
        subtitleLabel = titles.item(new Label(100, Component.empty()).align(TextNode.Align.CENTER).color(t.inkDim()).tooltipWhenCut(true));
        subtitleLabel.sizing(Sizing.fill(), Sizing.content());
        subtitleLabel.visible(false);
        Button config = header.item(Button.icon(14, Icons::gear, this::openConfig));
        config.tooltip(Component.translatable("deathshelper_ld.config"));

        deathList = new VirtualList<>(100, 100, ROW_HEIGHT, (index, position, width) -> new EntryRow(index, width));
        deathList.sizing(Sizing.fill(), Sizing.expand());
        deathList.margins(Insets.of(2));
        listPane.item(deathList);

        Flex searchBar = listPane.item(Flex.row().gap(4).padding(Insets.of(4, 5)).alignItems(Align.CENTER).backgroundFill(t.surfaceAlt()));
        searchBar.sizing(Sizing.fill(), Sizing.content());
        searchBar.item(Icons.search(12, t.inkDim()));
        searchField = new TextField(100, "", this::search);
        searchField.size(100, 16);
        searchField.hint(Component.translatable("deathshelper_ld.search_hint").getString());
        searchField.maxLength(64);
        searchField.onSubmit(this::selectFirstMatch);
        searchField.sizing(Sizing.expand(), Sizing.content());
        searchBar.item(searchField);

        // -- the selected death

        Flex detailPane = root.second();
        detailPane.backgroundFill(t.surface()).padding(4);
        detailScroll = new ScrollPanel(100, 100, Flex.column());
        detailScroll.sizing(Sizing.fill(), Sizing.expand());
        detailPane.item(detailScroll);

        refreshList();
        refreshHeader();
        rebuildDetail(false);
    }

    public DeathLogStorage storage() {
        return storage;
    }

    /** Selects entry {@code listIndex} of {@link #storage()}'s list, as a click on its row does. */
    public void select(int listIndex) {
        if (entry(listIndex) == null) return;

        boolean changed = listIndex != selectedIndex;
        selectedIndex = listIndex;
        requestComplete(listIndex);

        int position = visible.indexOf(listIndex);
        if (position >= 0) deathList.scrollToIndex(position);
        if (changed) rebuildDetail(false);
    }

    /** The complete version of entry {@code listIndex} replaced its summary. */
    public void onCompleteInfo(int listIndex) {
        if (listIndex == selectedIndex) rebuildDetail(false);
    }

    // -- screen

    @Override
    protected void init() {
        // A big GUI scale in a small window needs the room more than the margin.
        root.padding(width < 420 || height < 260 ? 4 : 15);
        super.init();
    }

    @Override
    public void added() {
        super.added();
        // Answers that arrived while another screen was open (the settings) went nowhere: ask again.
        requested.clear();
        requestComplete(selectedIndex);
    }

    @Override
    protected void onCanvasResized(float width, float height) {
        // Also runs when coming back from the settings, which may have flipped the order.
        refreshList();
        refreshHeader();
        rebuildDetail(true);
    }

    @Override
    protected void onCanvasFrame(float partialTick) {
        // A death while the screen is open (the game keeps running) grows the list behind its back.
        if (storage.getDeathInfoList().size() != knownSize) {
            if (selectedIndex >= storage.getDeathInfoList().size()) selectedIndex = -1;
            refreshList();
            refreshHeader();
            rebuildDetail(true);
        }

        // The details wrap to the pane, which follows the window and the divider.
        if (root.needsLayout()) root.layout();
        if (detailScroll.innerWidth() != detailWidth || detailScroll.height() != detailHeight) rebuildDetail(true);
    }

    @Override
    protected boolean onCanvasKeyPressed(int key, int modifiers) {
        if (canvas.hasPopup()) return false;
        if (key == GLFW.GLFW_KEY_F && hasControlDown()) {
            canvas.focus(searchField);
            return true;
        }
        if (input.focusedNode() == searchField) return false;

        if (key == GLFW.GLFW_KEY_UP || key == GLFW.GLFW_KEY_DOWN) {
            moveSelection(key == GLFW.GLFW_KEY_UP ? -1 : 1);
            return true;
        }
        if (key == GLFW.GLFW_KEY_DELETE && canDelete && entry(selectedIndex) != null) {
            confirmDelete(selectedIndex);
            return true;
        }
        return false;
    }

    @Override
    protected void drawBackground(GuiGraphics graphics) {
        renderTransparentBackground(graphics);
    }

    /** Like vanilla menus: singleplayer stops while you browse (multiplayer can't pause anyway). */
    @Override
    public boolean isPauseScreen() {
        return true;
    }

    @Override
    public void onClose() {
        Minecraft.getInstance().setScreen(parent);
    }

    private void openConfig() {
        Minecraft.getInstance().setScreen(DeathsHelperConfigScreen.create(this));
    }

    // -- list

    private @Nullable DeathInfo entry(int index) {
        var list = storage.getDeathInfoList();
        return index >= 0 && index < list.size() ? list.get(index) : null;
    }

    /** Where the entry an action was opened for is now: its index, unless the list changed under it. */
    private int locate(int index, int fingerprint) {
        var list = storage.getDeathInfoList();
        if (index >= 0 && index < list.size() && list.get(index).fingerprint() == fingerprint) return index;
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).fingerprint() == fingerprint) return i;
        }
        return -1;
    }

    private void refreshList() {
        var list = storage.getDeathInfoList();
        knownSize = list.size();

        var needle = query.strip().toLowerCase(Locale.ROOT);
        var matches = new ArrayList<Integer>();
        for (int i = 0; i < list.size(); i++) {
            if (needle.isEmpty() || list.get(i).createSearchString().contains(needle)) matches.add(i);
        }
        if (DeathsHelperConfig.get().newestFirst) Collections.reverse(matches);

        visible = matches;
        deathList.emptyText(Component.translatable(list.isEmpty() ? "deathshelper_ld.no_deaths" : "deathshelper_ld.no_matches"));
        deathList.items(matches);
    }

    private void refreshHeader() {
        int size = storage.getDeathInfoList().size();
        if (storage instanceof RemoteDeathLogStorage remote) {
            titleLabel.text(Component.translatable("deathshelper_ld.death_list_title.remote", remote.playerName(), remote.totalCount()));
            subtitleLabel.text(Component.translatable("deathshelper_ld.showing_newest", size));
            subtitleLabel.visible(remote.firstIndex() > 0);
        } else {
            titleLabel.text(Component.translatable("deathshelper_ld.death_list_title", size));
            subtitleLabel.visible(false);
        }
    }

    private void search(String text) {
        query = text;
        refreshList();
    }

    private void selectFirstMatch() {
        if (visible.isEmpty()) return;
        select(visible.getFirst());
        canvas.focus(null);
    }

    private void moveSelection(int step) {
        if (visible.isEmpty()) return;
        int position = visible.indexOf(selectedIndex);
        int next = position < 0 ? (step > 0 ? 0 : visible.size() - 1) : Mth.clamp(position + step, 0, visible.size() - 1);
        select(visible.get(next));
    }

    private void requestComplete(int index) {
        var info = entry(index);
        if (info != null && info.isPartial() && storage instanceof RemoteDeathLogStorage remote && requested.add(info.fingerprint())) {
            remote.fetchCompleteInfo(info);
        }
    }

    // -- actions

    private void openContextMenu(int index, float x, float y) {
        var info = entry(index);
        if (info == null) return;
        int fingerprint = info.fingerprint();

        var menu = ContextMenu.create();
        menu.item(new ContextMenu.Item(Component.translatable("deathshelper_ld.action.restore"), () -> confirmRestore(locate(index, fingerprint)), restoreBlockedReason == null));
        if (coordinates(info) != null) {
            menu.item(new ContextMenu.Item(Component.translatable("deathshelper_ld.action.copy_coordinates"), () -> copyPosition(index, fingerprint, false), true));
        }
        if (teleportCommand(info) != null) {
            menu.item(new ContextMenu.Item(Component.translatable("deathshelper_ld.action.copy_teleport"), () -> copyPosition(index, fingerprint, true), true));
        }
        if (canDelete) {
            menu.item(new ContextMenu.Item(Component.translatable("deathshelper_ld.action.delete").withStyle(ChatFormatting.RED), () -> confirmDelete(locate(index, fingerprint)), true));
        }
        menu.open(canvas, x, y);

        if (restoreBlockedReason != null && canvas.topPopup() != null) explainDisabled(canvas.topPopup(), restoreBlockedReason);
    }

    /** Menu items take no tooltip: hand the reason to the disabled (Restore) button once the menu is built. */
    private static void explainDisabled(CanvasNode node, Component reason) {
        if (node instanceof Button button && !button.isEnabled()) {
            button.tooltip(reason);
        } else if (node instanceof CanvasGroup group) {
            for (var child : group.children()) explainDisabled(child, reason);
        }
    }

    private void restore(int index, int fingerprint, boolean add) {
        int at = locate(index, fingerprint);
        if (restoreBlockedReason != null || at < 0) return;

        storage.restore(at, add);
        Toast.text(canvas, Component.translatable("deathshelper_ld.restore_requested"), canvas.theme().accent());
    }

    /**
     * A restore hands out a second copy of items that are usually also in the grave, and replaces the target's current
     * inventory: ask first, like delete does.
     */
    private void confirmRestore(int index) {
        var info = entry(index);
        if (info == null || restoreBlockedReason != null) return;
        int fingerprint = info.fingerprint();

        Theme t = canvas.theme();
        float width = Math.min(280, canvas.width() - 20);
        int textWidth = (int) (width - 20);

        Flex dialog = Flex.column().gap(6).padding(Insets.of(10));
        dialog.sizing(Sizing.fixed(width), Sizing.content());
        dialog.background(r -> t.widgets().popup().create(0, 0, r.width(), r.height()));
        dialog.item(TextNode.of(Component.translatable("deathshelper_ld.restore_confirm.title")).color(t.ink()).shadow(true).maxWidth(textWidth));
        dialog.item(TextNode.of(Component.translatable("deathshelper_ld.restore_confirm.body", info.getListName())).color(t.inkMid()).maxWidth(textWidth));
        if (storage.canAdd()) dialog.item(TextNode.of(Component.translatable("deathshelper_ld.restore_confirm.add")).color(t.inkMid()).maxWidth(textWidth));
        dialog.item(TextNode.of(Component.translatable("deathshelper_ld.restore_confirm.grave")).color(t.inkMid()).maxWidth(textWidth));
        dialog.item(TextNode.of(Component.translatable("deathshelper_ld.restore_confirm.kept")).color(t.inkMid()).maxWidth(textWidth));
        info.restoredMarker().ifPresent(marker -> dialog.item(TextNode.of(Component.translatable("deathshelper_ld.restore_confirm.already", marker)
                .withStyle(ChatFormatting.RED)).maxWidth(textWidth)));
        info.incompleteMarker().ifPresent(missing -> dialog.item(TextNode.of(Component.translatable("deathshelper_ld.restore_confirm.incomplete", missing)
                .withStyle(ChatFormatting.GOLD)).maxWidth(textWidth)));
        dialog.item(TextNode.of(info.getTitle()).color(t.inkDim()).maxWidth(textWidth));

        Modal[] modal = new Modal[1];
        Flex buttons = dialog.item(Flex.row().gap(4));
        buttons.sizing(Sizing.fill(), Sizing.content());
        buttons.margins(Insets.of(4, 0, 0, 0));
        buttons.spacer();
        buttons.item(dialogButton(Component.translatable("gui.cancel"), () -> modal[0].close()));
        if (storage.canAdd()) {
            buttons.item(dialogButton(Component.translatable("deathshelper_ld.action.add"), () -> {
                modal[0].close();
                restore(index, fingerprint, true);
            })).tooltip(Component.translatable("deathshelper_ld.action.add.tooltip"));
        }
        buttons.item(dialogButton(Component.translatable("deathshelper_ld.action.replace"), () -> {
            modal[0].close();
            restore(index, fingerprint, false);
        }));

        dialog.layoutIn(-1, -1);
        modal[0] = Modal.open(canvas, dialog);
    }

    private void copyPosition(int index, int fingerprint, boolean teleport) {
        var info = entry(locate(index, fingerprint));
        var text = info == null ? null : teleport ? teleportCommand(info) : coordinates(info);
        if (text == null) return;

        Minecraft.getInstance().keyboardHandler.setClipboard(text);
        copied();
    }

    private static @Nullable String coordinates(DeathInfo info) {
        if (!(info.getProperty(DeathInfo.COORDINATES_KEY).orElse(null) instanceof CoordinatesProperty property)) return null;
        var pos = property.coordinates();
        return pos.getX() + " " + pos.getY() + " " + pos.getZ();
    }

    private static @Nullable String teleportCommand(DeathInfo info) {
        var coordinates = coordinates(info);
        if (coordinates == null) return null;
        if (!(info.getProperty(DeathInfo.DIMENSION_KEY).orElse(null) instanceof StringProperty dimension) || dimension.data().isBlank()) return null;
        return "/execute in " + dimension.data() + " run tp @s " + coordinates;
    }

    private void confirmDelete(int index) {
        var info = entry(index);
        if (info == null || !canDelete) return;
        int fingerprint = info.fingerprint();

        Theme t = canvas.theme();
        float width = Math.min(260, canvas.width() - 20);
        int textWidth = (int) (width - 20);

        Flex dialog = Flex.column().gap(6).padding(Insets.of(10));
        dialog.sizing(Sizing.fixed(width), Sizing.content());
        dialog.background(r -> t.widgets().popup().create(0, 0, r.width(), r.height()));
        dialog.item(TextNode.of(Component.translatable("deathshelper_ld.delete_confirm.title")).color(t.ink()).shadow(true).maxWidth(textWidth));
        dialog.item(TextNode.of(Component.translatable("deathshelper_ld.delete_confirm.body", info.getListName())).color(t.inkMid()).maxWidth(textWidth));
        dialog.item(TextNode.of(info.getTitle()).color(t.inkDim()).maxWidth(textWidth));

        Modal[] modal = new Modal[1];
        Flex buttons = dialog.item(Flex.row().gap(4));
        buttons.sizing(Sizing.fill(), Sizing.content());
        buttons.margins(Insets.of(4, 0, 0, 0));
        buttons.spacer();
        buttons.item(dialogButton(Component.translatable("gui.cancel"), () -> modal[0].close()));
        buttons.item(dialogButton(Component.translatable("deathshelper_ld.action.delete"), () -> {
            modal[0].close();
            delete(index, fingerprint);
        })).style(DeathsHelperTheme.DANGER);

        dialog.layoutIn(-1, -1);
        modal[0] = Modal.open(canvas, dialog);
    }

    private void delete(int index, int fingerprint) {
        int at = locate(index, fingerprint);
        if (at < 0) return;

        storage.delete(storage.getDeathInfoList().get(at));
        if (selectedIndex == at) {
            selectedIndex = -1;
        } else if (selectedIndex > at) {
            selectedIndex--;
        }

        // A pending request for an entry below the deleted one is answered for an index that moved and dropped.
        requested.clear();
        requestComplete(selectedIndex);

        refreshList();
        refreshHeader();
        rebuildDetail(selectedIndex >= 0);
    }

    private void give(ItemStack stack) {
        var client = Minecraft.getInstance();
        if (client.player == null) return;

        if (client.player.isCreative() && client.gameMode != null) {
            client.gameMode.handleCreativeModeItemDrop(stack.copy());
            Toast.text(canvas, Component.translatable("deathshelper_ld.item_spawned"), canvas.theme().accent());
        } else {
            client.keyboardHandler.setClipboard(GiveCommand.of(stack, client.player.getGameProfile().getName(), storage.registries()));
            copied();
        }
    }

    private void copied() {
        Toast.text(canvas, Component.translatable("deathshelper_ld.copied"), canvas.theme().accent());
    }

    // -- details

    private void rebuildDetail(boolean keepScroll) {
        detailWidth = detailScroll.innerWidth();
        detailHeight = detailScroll.height();
        float scroll = keepScroll ? detailScroll.scrollY() : 0;

        var info = entry(selectedIndex);
        Flex content;
        if (info == null) {
            content = centeredNote(Component.translatable("deathshelper_ld.no_info_selected_hint"));
        } else if (info.isPartial()) {
            content = centeredNote(Component.translatable("deathshelper_ld.death_info_loading"));
        } else {
            content = details(selectedIndex, info);
        }

        detailScroll.content(content);
        detailScroll.scrollTo(scroll);
    }

    private Flex centeredNote(Component text) {
        Theme t = canvas.theme();
        var note = Flex.column().justify(Justify.CENTER).alignItems(Align.CENTER);
        note.sizing(Sizing.fill(), Sizing.fixed(Math.max(0, detailHeight)));
        note.item(TextNode.of(text).align(TextNode.Align.CENTER).maxWidth((int) Math.max(1, detailWidth - 8)).color(t.ink()).shadow(true));
        return note;
    }

    private Flex details(int index, DeathInfo info) {
        Theme t = canvas.theme();
        var font = Minecraft.getInstance().font;
        float width = Math.max(40, detailWidth - 8);
        int fingerprint = info.fingerprint();

        Flex content = Flex.column().gap(4).padding(Insets.of(4, 4, 6, 4));
        content.sizing(Sizing.fill(), Sizing.content());

        Flex actions = Flex.row().gap(3);
        Button restore = actions.item(actionButton(Component.translatable("deathshelper_ld.action.restore"), () -> confirmRestore(locate(index, fingerprint))));
        restore.enabled(restoreBlockedReason == null);
        if (restoreBlockedReason != null) restore.tooltip(restoreBlockedReason);
        float actionsWidth = restore.width();
        if (canDelete) {
            Button delete = actions.item(actionButton(Component.translatable("deathshelper_ld.action.delete"), () -> confirmDelete(locate(index, fingerprint))));
            delete.style(DeathsHelperTheme.DANGER);
            actionsWidth += 3 + delete.width();
        }

        // The death message, with the actions beside it while there is room for both.
        float titleWidth = width - actionsWidth - 2 * 8;
        boolean beside = titleWidth >= 100;
        var title = TextNode.of(info.getTitle()).color(t.ink()).shadow(true).maxWidth((int) (beside ? titleWidth : width));
        if (beside) {
            Flex head = content.item(Flex.row().gap(8).alignItems(Align.CENTER));
            head.sizing(Sizing.fill(), Sizing.content());
            head.item(title);
            head.spacer();
            head.item(actions);
        } else {
            content.item(title);
            content.item(actions);
        }

        Flex line = content.item(Flex.row());
        line.sizing(Sizing.fill(), Sizing.fixed(1));
        line.backgroundFill(t.hairline());

        // Property names and values, as two columns; long values wrap in theirs.
        var names = info.getLeftColumnText();
        var values = info.getRightColumnText();
        int rows = Math.min(names.size(), values.size());
        if (rows > 0) {
            float nameWidth = 0;
            for (int i = 0; i < rows; i++) nameWidth = Math.max(nameWidth, font.width(names.get(i)));
            nameWidth = Math.min(nameWidth, width * 0.45f);
            float valueWidth = Math.max(20, width - nameWidth - 6);

            Flex properties = content.item(Flex.column().gap(2));
            for (int i = 0; i < rows; i++) {
                Flex row = properties.item(Flex.row().gap(6));
                row.item(TextNode.of(names.get(i)).shadow(true).maxWidth((int) nameWidth)).sizing(Sizing.fixed(nameWidth), Sizing.content());
                row.item(TextNode.of(values.get(i)).color(t.ink()).maxWidth((int) valueWidth));
            }
        }

        var items = info.getPlayerItems();
        var armor = info.getPlayerArmor();
        if (!items.isEmpty() || !armor.isEmpty()) content.item(inventory(items, armor)).margins(Insets.of(2, 0, 0, 0));

        for (var property : info.properties().values()) {
            if (!(property instanceof ItemListProperty itemList)) continue;
            var listed = itemList.displayedItems();
            int hidden = Math.max(0, listed.size() - MAX_LISTED_ITEMS) + (property instanceof ExtraItemsProperty extra ? extra.omitted() : 0);
            if (listed.isEmpty() && hidden == 0) continue;
            content.item(TextNode.of(property.getName()).shadow(true).maxWidth((int) width)).margins(Insets.of(4, 0, 0, 0));
            if (!listed.isEmpty()) content.item(slotPanel(listed.subList(0, Math.min(MAX_LISTED_ITEMS, listed.size())), width));
            if (hidden > 0) content.item(TextNode.of(Component.translatable("deathshelper_ld.info.items_hidden", hidden)).color(t.inkMid()).maxWidth((int) width));
        }

        return content;
    }

    private Button actionButton(Component label, Runnable action) {
        return new Button(Minecraft.getInstance().font.width(label) + 12, ACTION_HEIGHT, label, action);
    }

    private Button dialogButton(Component label, Runnable action) {
        return new Button(Math.max(60, Minecraft.getInstance().font.width(label) + 16), 18, label, action);
    }

    /** The inventory overlay texture (its used region is 210×107) with the items in its slots. */
    private CanvasGroup inventory(List<ItemStack> items, List<ItemStack> armor) {
        var group = new CanvasGroup();
        group.add(new ImageNode(INVENTORY_OVERLAY).textureSize(256, 256).region(0, 0, 210, 107).bounds(0, 0, 210, 107));

        for (int column = 0; column < 9; column++) {
            for (int row = 0; row < 3; row++) slot(group, items, 9 + row * 9 + column, 8 + column * 18, 25 + row * 18);
            slot(group, items, column, 8 + column * 18, 83);
        }
        slot(group, items, 36, 186, 8);
        // feet (0) at the bottom, head (3) at the top
        for (int i = 0; i < 4; i++) slot(group, armor, i, 186, 83 - i * 18);

        return group;
    }

    private void slot(CanvasGroup group, List<ItemStack> stacks, int index, float x, float y) {
        if (index < stacks.size() && !stacks.get(index).isEmpty()) group.add(new ItemSlot(stacks.get(index), x, y));
    }

    /** Items the overlay has no place for, in a vanilla-style panel of slots that wraps to the pane. */
    private CanvasGroup slotPanel(List<ItemStack> stacks, float width) {
        int columns = Math.max(1, Math.min(stacks.size(), (int) ((width - 14) / SLOT)));
        int rows = (stacks.size() + columns - 1) / columns;
        float panelWidth = 14 + columns * SLOT, panelHeight = 14 + rows * SLOT;

        var group = new CanvasGroup();
        group.add(Shapes.rect(0, 0, panelWidth, panelHeight).fill(0xFF000000));
        group.add(Shapes.rect(1, 1, panelWidth - 2, panelHeight - 2).fill(0xFFFFFFFF));
        group.add(Shapes.rect(3, 3, panelWidth - 4, panelHeight - 4).fill(0xFF555555));
        group.add(Shapes.rect(3, 3, panelWidth - 6, panelHeight - 6).fill(0xFFC6C6C6));

        for (int i = 0; i < stacks.size(); i++) {
            float x = 7 + (i % columns) * SLOT, y = 7 + (float) (i / columns) * SLOT;
            group.add(Shapes.rect(x, y, SLOT, SLOT).fill(0xFF373737));
            group.add(Shapes.rect(x + 1, y + 1, SLOT - 1, SLOT - 1).fill(0xFFFFFFFF));
            group.add(Shapes.rect(x + 1, y + 1, SLOT - 2, SLOT - 2).fill(0xFF8B8B8B));
            if (!stacks.get(i).isEmpty()) group.add(new ItemSlot(stacks.get(i), x + 1, y + 1));
        }

        return group;
    }

    private List<Component> itemTooltip(ItemStack stack) {
        var client = Minecraft.getInstance();
        boolean creative = client.player != null && client.player.isCreative();
        var flag = client.options.advancedItemTooltips ? TooltipFlag.ADVANCED : TooltipFlag.NORMAL;
        if (creative) flag = flag.asCreative();
        var context = client.level != null ? Item.TooltipContext.of(client.level) : Item.TooltipContext.of(storage.registries());

        var lines = new ArrayList<>(stack.getTooltipLines(context, client.player, flag));
        lines.add(Component.translatable(creative ? "deathshelper_ld.action.give_item.spawn" : "deathshelper_ld.action.give_item.copy_give").withStyle(ChatFormatting.GRAY));
        return lines;
    }

    /** One row of the log: time of death over the death message. */
    private final class EntryRow extends CanvasGroup implements Interactive {

        private final int index;
        private final float width;
        private final CanvasGroup text = new CanvasGroup();
        private @Nullable ShapeNode background;
        private boolean hovered, selected;
        private float slide;

        EntryRow(int index, float width) {
            this.index = index;
            this.width = width;

            Theme t = canvas.theme();
            var info = entry(index);
            int textWidth = (int) Math.max(8, width - 12 - ROW_SLIDE);
            if (info != null) {
                text.add(TextNode.of(info.getListName()).at(0, 6).color(t.ink()).shadow(true).maxWidth(textWidth).ellipsis(true));
                text.add(TextNode.of(info.getTitle()).at(0, 16).color(t.inkMid()).maxWidth(textWidth).ellipsis(true));
            }
            text.pickable(false);

            selected = index == selectedIndex;
            slide = selected ? ROW_SLIDE : 0;
            text.at(6 + slide, 0);
            add(text);
            restyle();
        }

        private void restyle() {
            if (background != null) remove(background);
            background = null;

            Theme t = canvas.theme();
            if (selected) {
                background = Shapes.rect(0.5f, 0.5f, width - 1, ROW_HEIGHT - 1).fill(Colors.withAlpha(t.accent(), 0x30)).stroke(t.accent(), 1);
            } else if (hovered) {
                background = Shapes.rect(0, 0, width, ROW_HEIGHT).fill(Colors.withAlpha(t.ink(), 0x20));
            }
            if (background != null) add(0, background).pickable(false);
        }

        /** The text slides in a little while the row is hovered or selected. */
        private void slide() {
            float target = hovered || selected ? ROW_SLIDE : 0;
            canvas.animate(this, Animation.between(slide, target, 150, Easing.OUT_CUBIC, value -> {
                slide = value;
                text.at(6 + value, 0);
            }));
        }

        @Override
        protected void draw(CanvasRenderContext ctx) {
            // Rows outlive selection changes: restyle here instead of rebuilding every row.
            if (selected != (index == selectedIndex)) {
                selected = !selected;
                restyle();
                slide();
            }
            super.draw(ctx);
        }

        @Override
        public Rect bounds() {
            return new Rect(0, 0, width, ROW_HEIGHT);
        }

        @Override
        public void onHoverChanged(boolean hovered) {
            this.hovered = hovered;
            restyle();
            slide();
        }

        @Override
        public boolean onMouseDown(float x, float y, int button) {
            if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
                UiSounds.click();
                select(index);
                return true;
            }
            if (button == GLFW.GLFW_MOUSE_BUTTON_RIGHT) {
                select(index);
                float[] at = localToRoot(x, y);
                openContextMenu(index, at[0], at[1]);
                return true;
            }
            return false;
        }

        @Override
        public Cursor cursor() {
            return Cursor.HAND;
        }
    }

    /** An item of the selected death: its tooltip with a hint, and middle-click to spawn it or copy a /give. */
    private final class ItemSlot extends CanvasGroup implements Interactive {

        private final ItemStack stack;
        private final ShapeNode highlight = Shapes.rect(0, 0, 16, 16).fill(0x80FFFFFF);

        ItemSlot(ItemStack stack, float x, float y) {
            this.stack = stack;
            at(x, y);
            highlight.visible(false);
            highlight.pickable(false);
            add(highlight);
            add(ItemStackNode.of(stack, 0, 0).stackTooltip(false));
            tooltip(() -> itemTooltip(stack));
        }

        @Override
        public Rect bounds() {
            return new Rect(0, 0, 16, 16);
        }

        @Override
        public void onHoverChanged(boolean hovered) {
            highlight.visible(hovered);
        }

        @Override
        public boolean onMouseDown(float x, float y, int button) {
            if (button != GLFW.GLFW_MOUSE_BUTTON_MIDDLE) return false;
            give(stack);
            return true;
        }
    }
}
