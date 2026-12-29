package kr.dalmarket.economy;

import kr.dalmarket.db.DatabaseManager;
import kr.dalmarket.runtime.SidebarHudManager;
import kr.dalmarket.social.CombatTagService;
import kr.dalmarket.social.PlayerSettingsService;
import kr.dalmarket.ui.ItemCodecHelper;
import kr.dalmarket.ui.UiTheme;
import net.minecraft.ChatFormatting;
import net.minecraft.core.HolderLookup;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Personal Cloud Vault:
 * - 5 pages x 45 storage slots (0..44), Row 5 (45..53) locked navigation & unlock bar
 * - Page 1 free, Pages 2..5 costs: {0, 5_000, 15_000, 30_000, 50_000} 달빛
 * - Single-session lock per player, Row 5 completely isolated from item movement
 * - Atomic SQLite SNBT snapshot save on close, page-switch, disconnect, and server shutdown
 * - Blocked while in combat
 */
public final class VaultService {
	public static final int MAX_PAGES = 5;
	public static final int STORAGE_SLOTS = 45; // Rows 0..4 (0..44)
	public static final long[] PAGE_COSTS = {0L, 5_000L, 15_000L, 30_000L, 50_000L};

	private final DatabaseManager db;
	private final EconomyService economy;
	private final PlayerSettingsService settings;
	private final CombatTagService combat;
	private final SidebarHudManager sidebar;

	private final Map<UUID, VaultSession> openSessions = new ConcurrentHashMap<>();

	private static final class VaultSession {
		final UUID ownerUuid;
		final ServerPlayer player;
		final int page;
		final SimpleContainer container;
		final HolderLookup.Provider registries;
		final AtomicBoolean saved = new AtomicBoolean(false);
		VaultMenu menu;

		VaultSession(ServerPlayer player, int page, SimpleContainer container) {
			this.ownerUuid = player.getUUID();
			this.player = player;
			this.page = page;
			this.container = container;
			this.registries = player.level().registryAccess();
		}
	}

	public VaultService(DatabaseManager db, EconomyService economy, PlayerSettingsService settings,
	                    CombatTagService combat, SidebarHudManager sidebar) {
		this.db = db;
		this.economy = economy;
		this.settings = settings;
		this.combat = combat;
		this.sidebar = sidebar;
	}

	public int getUnlockedPages(UUID uuid) {
		return db.inTransaction(conn -> {
			try (PreparedStatement ps = conn.prepareStatement("SELECT unlocked_pages FROM player_vault_meta WHERE uuid = ?")) {
				ps.setString(1, uuid.toString());
				try (ResultSet rs = ps.executeQuery()) {
					if (rs.next()) {
						return Math.max(1, Math.min(MAX_PAGES, rs.getInt(1)));
					}
				}
			}
			return 1;
		});
	}

	public void openVault(ServerPlayer player, int requestedPage) {
		UUID uuid = player.getUUID();
		if (combat.isInCombat(uuid)) {
			player.sendSystemMessage(Component.literal("✖ 전투 중에는 클라우드 창고를 열 수 없습니다! (" + combat.remainingSeconds(uuid) + "초 남음)")
				.withStyle(ChatFormatting.RED));
			return;
		}

		int page = Math.max(1, Math.min(MAX_PAGES, requestedPage));
		int unlocked = getUnlockedPages(uuid);
		if (page > unlocked) {
			player.sendSystemMessage(Component.literal("✖ " + page + "페이지는 아직 잠겨 있습니다! (현재 해금: " + unlocked + "/5페이지)")
				.withStyle(ChatFormatting.RED));
			page = unlocked;
		}

		// Flush any previously open session for this player (single-session lock)
		VaultSession existing = openSessions.get(uuid);
		if (existing != null) {
			saveSession(existing);
			openSessions.remove(uuid, existing);
		}

		SimpleContainer container = new SimpleContainer(54);
		loadPageIntoContainer(uuid, page, container, player.level().registryAccess());

		VaultSession session = new VaultSession(player, page, container);
		openSessions.put(uuid, session);

		boolean rp = settings.get(uuid).resourcePackUi();
		final int finalPage = page;
		Component title = UiTheme.containerTitle(UiTheme.GUI_VAULT, "클라우드 창고 [" + finalPage + "/5]", rp);

		player.openMenu(new MenuProvider() {
			@Override
			public Component getDisplayName() {
				return title;
			}

			@Override
			public AbstractContainerMenu createMenu(int syncId, Inventory playerInv, Player p) {
				VaultMenu menu = new VaultMenu(syncId, playerInv, container, session, unlocked, rp);
				session.menu = menu;
				menu.renderNavBar();
				return menu;
			}
		});
		UiTheme.playPrivateSound(player, SoundEvents.ENDER_CHEST_OPEN, 0.5f, 1.1f);
	}

	public void flushAndClose(ServerPlayer player) {
		if (player == null) return;
		VaultSession session = openSessions.remove(player.getUUID());
		if (session != null) {
			saveSession(session);
			if (!player.isRemoved() && session.menu != null && player.containerMenu == session.menu) {
				player.closeContainer();
			}
		}
	}

	public void flushAllOpenVaults() {
		List<VaultSession> snapshot = new ArrayList<>(openSessions.values());
		openSessions.clear();
		for (VaultSession session : snapshot) {
			saveSession(session);
		}
	}

	private void loadPageIntoContainer(UUID uuid, int page, SimpleContainer container, HolderLookup.Provider registries) {
		db.inTransactionVoid(conn -> {
			try (PreparedStatement ps = conn.prepareStatement("""
				SELECT slot, item_id, item_count, item_snbt
				FROM player_vault_slots
				WHERE uuid = ? AND page = ?
			""")) {
				ps.setString(1, uuid.toString());
				ps.setInt(2, page);
				try (ResultSet rs = ps.executeQuery()) {
					while (rs.next()) {
						int slot = rs.getInt(1);
						if (slot < 0 || slot >= STORAGE_SLOTS) continue;
						ItemStack stack = ItemCodecHelper.decode(rs.getString(4), rs.getString(2), rs.getInt(3), registries);
						if (!stack.isEmpty()) {
							container.setItem(slot, stack);
						}
					}
				}
			}
		});
	}

	private void saveSession(VaultSession session) {
		if (!session.saved.compareAndSet(false, true)) return;
		// Snapshot items 0..44 before writing
		List<SlotSnapshot> items = new ArrayList<>();
		for (int i = 0; i < STORAGE_SLOTS; i++) {
			ItemStack stack = session.container.getItem(i);
			if (!stack.isEmpty()) {
				String itemId = ItemCodecHelper.itemIdOf(stack);
				String snbt = ItemCodecHelper.encode(stack, session.registries);
				items.add(new SlotSnapshot(i, itemId, stack.getCount(), snbt));
			}
		}

		db.inTransactionVoid(conn -> {
			try (PreparedStatement del = conn.prepareStatement("DELETE FROM player_vault_slots WHERE uuid = ? AND page = ?")) {
				del.setString(1, session.ownerUuid.toString());
				del.setInt(2, session.page);
				del.executeUpdate();
			}
			if (!items.isEmpty()) {
				try (PreparedStatement ins = conn.prepareStatement("""
					INSERT INTO player_vault_slots (uuid, page, slot, item_id, item_count, item_snbt)
					VALUES (?, ?, ?, ?, ?, ?)
				""")) {
					for (SlotSnapshot s : items) {
						ins.setString(1, session.ownerUuid.toString());
						ins.setInt(2, session.page);
						ins.setInt(3, s.slot());
						ins.setString(4, s.itemId());
						ins.setInt(5, s.count());
						ins.setString(6, s.snbt());
						ins.addBatch();
					}
					ins.executeBatch();
				}
			}
		});
	}

	private record SlotSnapshot(int slot, String itemId, int count, String snbt) {}

	public record UnlockResult(boolean success, String message, int newUnlockedPages) {}

	public UnlockResult unlockNextPage(UUID uuid, String name) {
		long now = System.currentTimeMillis();
		return db.inTransaction(conn -> {
			int unlocked = 1;
			try (PreparedStatement ps = conn.prepareStatement("SELECT unlocked_pages FROM player_vault_meta WHERE uuid = ?")) {
				ps.setString(1, uuid.toString());
				try (ResultSet rs = ps.executeQuery()) {
					if (rs.next()) unlocked = Math.max(1, Math.min(MAX_PAGES, rs.getInt(1)));
				}
			}
			if (unlocked >= MAX_PAGES) {
				return new UnlockResult(false, "이미 모든 창고 페이지(5/5)를 해금했습니다!", unlocked);
			}
			int nextPage = unlocked + 1;
			long cost = PAGE_COSTS[nextPage - 1];
			economy.ensureAccountInternal(conn, uuid, name);
			long bal = economy.getBalanceInternal(conn, uuid);
			if (bal < cost) {
				return new UnlockResult(false, nextPage + "페이지 해금 비용(" + EconomyService.formatMoney(cost) + ")이 부족합니다.", unlocked);
			}

			economy.updateBalanceInternal(conn, uuid, bal - cost);
			economy.auditInternal(conn, uuid.toString(), null, "VAULT_UNLOCK", -cost, "page=" + nextPage);

			try (PreparedStatement ps = conn.prepareStatement("""
				INSERT INTO player_vault_meta (uuid, unlocked_pages, updated_at)
				VALUES (?, ?, ?)
				ON CONFLICT(uuid) DO UPDATE SET
					unlocked_pages = excluded.unlocked_pages,
					updated_at = excluded.updated_at
			""")) {
				ps.setString(1, uuid.toString());
				ps.setInt(2, nextPage);
				ps.setLong(3, now);
				ps.executeUpdate();
			}
			return new UnlockResult(true, "클라우드 창고 " + nextPage + "페이지를 해금했습니다! (" + EconomyService.formatMoney(cost) + " 차감)", nextPage);
		});
	}

	private final class VaultMenu extends ChestMenu {
		private final SimpleContainer container;
		private final VaultSession session;
		private int unlockedPages;
		private final boolean rp;

		VaultMenu(int syncId, Inventory playerInv, SimpleContainer container, VaultSession session, int unlockedPages, boolean rp) {
			super(MenuType.GENERIC_9x6, syncId, playerInv, container, 6);
			this.container = container;
			this.session = session;
			this.unlockedPages = unlockedPages;
			this.rp = rp;
		}

		void renderNavBar() {
			// Slot 45: Prev Page
			if (session.page > 1) {
				container.setItem(45, UiTheme.iconButton("icon_prev", "이전 페이지 (" + (session.page - 1) + "/5)", 0xFACC15, List.of(
					UiTheme.line("▸ 클릭하여 이전 창고 페이지로 이동", 0xCBD5E1)
				), rp, Items.ARROW));
			} else {
				container.setItem(45, UiTheme.invisibleSpacer(rp));
			}

			// Slots 46..50: Pages 1..5
			for (int p = 1; p <= MAX_PAGES; p++) {
				int slot = 45 + p; // 46..50
				boolean isCurrent = p == session.page;
				boolean isUnlocked = p <= unlockedPages;
				boolean isNextUnlock = p == unlockedPages + 1;
				long cost = PAGE_COSTS[p - 1];

				if (isCurrent) {
					container.setItem(slot, UiTheme.itemCard(new ItemStack(Items.ENDER_CHEST),
						"★ 창고 " + p + "페이지 (현재)", 0x4ADE80, List.of(
							UiTheme.line("현재 열람 중인 페이지입니다.", 0xCBD5E1),
							UiTheme.line("닫거나 이동 시 SQLite에 자동 저장됩니다.", 0x5EEAD4)
						)));
				} else if (isUnlocked) {
					container.setItem(slot, UiTheme.itemCard(new ItemStack(Items.CHEST),
						"창고 " + p + "페이지", 0x67E8F9, List.of(
							UiTheme.line("▸ 클릭하여 " + p + "페이지로 이동", 0x4ADE80)
						)));
				} else if (isNextUnlock) {
					container.setItem(slot, UiTheme.itemCard(new ItemStack(Items.GOLD_BLOCK),
						"🔒 " + p + "페이지 해금하기", 0xFACC15, List.of(
							UiTheme.kvLine("해금 비용", EconomyService.formatMoney(cost), 0xFACC15),
							UiTheme.line("▸ 클릭하여 영구 해금 (+45칸)", 0x4ADE80)
						)));
				} else {
					container.setItem(slot, UiTheme.itemCard(new ItemStack(Items.IRON_BARS),
						"🔒 " + p + "페이지 (잠김)", 0x94A3B8, List.of(
							UiTheme.kvLine("해금 비용", EconomyService.formatMoney(cost), 0x94A3B8),
							UiTheme.line((p - 1) + "페이지를 먼저 해금해 주세요.", 0x64748B)
						)));
				}
			}

			// Slot 51: Divider spacer (matches gui_vault vertical separator)
			container.setItem(51, UiTheme.invisibleSpacer(rp));

			// Slot 52: Next Page (if available) or Vault Info (matches gui_vault boxed slot 52)
			if (session.page < unlockedPages) {
				container.setItem(52, UiTheme.iconButton("icon_next", "다음 페이지 (" + (session.page + 1) + "/5)", 0xFACC15, List.of(
					UiTheme.kvLine("해금 현황", unlockedPages + " / " + MAX_PAGES + " 페이지 (" + (unlockedPages * STORAGE_SLOTS) + "칸)", 0x5EEAD4),
					UiTheme.line("▸ 클릭하여 다음 창고 페이지로 이동", 0x4ADE80)
				), rp, Items.ARROW));
			} else {
				container.setItem(52, UiTheme.iconButton("icon_vault", "클라우드 창고 정보", 0xC084FC, List.of(
					UiTheme.kvLine("해금 현황", unlockedPages + " / " + MAX_PAGES + " 페이지 (" + (unlockedPages * STORAGE_SLOTS) + "칸)", 0x5EEAD4),
					UiTheme.line("모든 아이템과 인챈트가 안전하게 보존됩니다.", 0xCBD5E1)
				), rp, Items.BOOK));
			}

			// Slot 53: Save & Close
			container.setItem(53, UiTheme.iconButton("icon_close", "저장 후 닫기", 0xF87171, List.of(
				UiTheme.line("창고 내용을 즉시 저장하고 닫습니다.", 0xCBD5E1)
			), rp, Items.BARRIER));
		}

		@Override
		public boolean stillValid(Player player) {
			return !session.saved.get() && !combat.isInCombat(player.getUUID());
		}

		@Override
		public boolean canTakeItemForPickAll(ItemStack stack, Slot slot) {
			// Prevent double-click PICKUP_ALL from ever touching Row 5 nav slots (45..53)
			if (slot.container == this.container && slot.getContainerSlot() >= STORAGE_SLOTS) {
				return false;
			}
			return super.canTakeItemForPickAll(stack, slot);
		}

		@Override
		public ItemStack quickMoveStack(Player player, int index) {
			// Row 5 (45..53) completely isolated
			if (index >= STORAGE_SLOTS && index < 54) {
				return ItemStack.EMPTY;
			}
			Slot slot = this.slots.get(index);
			if (slot == null || !slot.hasItem()) {
				return ItemStack.EMPTY;
			}
			ItemStack stack = slot.getItem();
			ItemStack copy = stack.copy();
			if (index < STORAGE_SLOTS) {
				// Storage (0..44) -> Player inventory (54..89)
				if (!this.moveItemStackTo(stack, 54, this.slots.size(), true)) {
					return ItemStack.EMPTY;
				}
			} else {
				// Player inventory (54..89) -> Storage (0..44) ONLY (never 45..53!)
				if (!this.moveItemStackTo(stack, 0, STORAGE_SLOTS, false)) {
					return ItemStack.EMPTY;
				}
			}
			if (stack.isEmpty()) {
				slot.setByPlayer(ItemStack.EMPTY);
			} else {
				slot.setChanged();
			}
			return copy;
		}

		@Override
		public void clicked(int slotIndex, int button, ContainerInput input, Player player) {
			if (slotIndex >= STORAGE_SLOTS && slotIndex < 54) {
				// Row 5 completely isolated from item movement (block SWAP, THROW, QUICK_CRAFT, QUICK_MOVE, PICKUP_ALL, CLONE)
				if (input == ContainerInput.PICKUP && player instanceof ServerPlayer sp) {
					handleNavClick(sp, slotIndex);
				}
				this.sendAllDataToRemote();
				return;
			}
			super.clicked(slotIndex, button, input, player);
		}

		private void handleNavClick(ServerPlayer sp, int slotIndex) {
			// Do not switch page if player is carrying an item on cursor (prevent accidental drop)
			if (!this.getCarried().isEmpty()) {
				sp.sendSystemMessage(Component.literal("✦ 손에 집고 있는 아이템을 먼저 내려놓은 뒤 버튼을 눌러주세요.").withStyle(ChatFormatting.YELLOW));
				return;
			}
			if (slotIndex == 45 && session.page > 1) {
				switchToPage(sp, session.page - 1);
			} else if (slotIndex == 52 && session.page < unlockedPages) {
				switchToPage(sp, session.page + 1);
			} else if (slotIndex >= 46 && slotIndex <= 50) {
				int targetPage = slotIndex - 45;
				if (targetPage == session.page) return;
				if (targetPage <= unlockedPages) {
					switchToPage(sp, targetPage);
				} else if (targetPage == unlockedPages + 1) {
					UnlockResult res = unlockNextPage(sp.getUUID(), sp.getName().getString());
					sp.sendSystemMessage(Component.literal((res.success() ? "✔ [창고] " : "✖ ") + res.message())
						.withStyle(res.success() ? ChatFormatting.GOLD : ChatFormatting.RED));
					if (res.success()) {
						this.unlockedPages = res.newUnlockedPages();
						UiTheme.playPrivateSound(sp, SoundEvents.PLAYER_LEVELUP, 0.7f, 1.3f);
						if (sidebar != null) sidebar.refreshNow(sp);
						renderNavBar();
						this.sendAllDataToRemote();
					}
				} else {
					sp.sendSystemMessage(Component.literal("✖ 이전 페이지를 먼저 해금해 주세요.").withStyle(ChatFormatting.RED));
				}
			} else if (slotIndex == 53) {
				sp.closeContainer();
			}
		}

		private void switchToPage(ServerPlayer sp, int nextPage) {
			saveSession(session);
			openSessions.remove(session.ownerUuid, session);
			openVault(sp, nextPage);
		}

		@Override
		public void removed(Player player) {
			super.removed(player);
			saveSession(session);
			openSessions.remove(session.ownerUuid, session);
			if (player instanceof ServerPlayer sp && !sp.isRemoved()) {
				UiTheme.playPrivateSound(sp, SoundEvents.ENDER_CHEST_CLOSE, 0.45f, 1.0f);
			}
		}
	}
}
