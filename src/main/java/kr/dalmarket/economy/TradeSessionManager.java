package kr.dalmarket.economy;

import kr.dalmarket.db.DatabaseManager;
import kr.dalmarket.runtime.SidebarHudManager;
import kr.dalmarket.social.CombatTagService;
import kr.dalmarket.social.PlayerSettingsService;
import kr.dalmarket.ui.ItemCodecHelper;
import kr.dalmarket.ui.UiTheme;
import net.minecraft.ChatFormatting;
import net.minecraft.core.HolderLookup;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.Style;
import net.minecraft.server.MinecraftServer;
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

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 1:1 Safe Player Trading with dual-view 6-row ChestMenu, escrow item isolation,
 * atomic SQLite coin settlement, 3-second dual confirmation countdown, and overflow mailbox delivery.
 */
public final class TradeSessionManager {
	public static final long REQUEST_EXPIRE_MS = 60_000L;
	public static final int COUNTDOWN_TICKS = 60; // 3 seconds

	private static final int[] LEFT_SLOTS = {
		9, 10, 11, 12,
		18, 19, 20, 21,
		27, 28, 29, 30
	};
	private static final int[] RIGHT_SLOTS = {
		14, 15, 16, 17,
		23, 24, 25, 26,
		32, 33, 34, 35
	};

	public record TradeRequest(UUID requesterUuid, String requesterName, UUID targetUuid, long expiresAt) {}

	private final DatabaseManager db;
	private final EconomyService economy;
	private final AuctionService auction;
	private final PlayerSettingsService settings;
	private final CombatTagService combat;
	private final SidebarHudManager sidebar;

	private final Map<UUID, TradeRequest> pendingRequests = new ConcurrentHashMap<>();
	private final Map<UUID, TradeSession> activeSessions = new ConcurrentHashMap<>();

	public TradeSessionManager(DatabaseManager db, EconomyService economy, AuctionService auction,
	                           PlayerSettingsService settings, CombatTagService combat, SidebarHudManager sidebar) {
		this.db = db;
		this.economy = economy;
		this.auction = auction;
		this.settings = settings;
		this.combat = combat;
		this.sidebar = sidebar;
	}

	public boolean isTrading(UUID uuid) {
		return activeSessions.containsKey(uuid);
	}

	public void requestTrade(ServerPlayer requester, ServerPlayer target) {
		if (requester.getUUID().equals(target.getUUID())) {
			requester.sendSystemMessage(Component.literal("✖ 자기 자신과는 교환할 수 없습니다.").withStyle(ChatFormatting.RED));
			return;
		}
		if (combat.isInCombat(requester.getUUID())) {
			requester.sendSystemMessage(Component.literal("✖ 전투 중에는 교환을 요청할 수 없습니다! (" + combat.remainingSeconds(requester.getUUID()) + "초 남음)").withStyle(ChatFormatting.RED));
			return;
		}
		if (combat.isInCombat(target.getUUID())) {
			requester.sendSystemMessage(Component.literal("✖ 상대방이 현재 전투 중입니다.").withStyle(ChatFormatting.RED));
			return;
		}
		if (activeSessions.containsKey(requester.getUUID())) {
			requester.sendSystemMessage(Component.literal("✖ 이미 다른 교환을 진행 중입니다.").withStyle(ChatFormatting.RED));
			return;
		}
		if (activeSessions.containsKey(target.getUUID())) {
			requester.sendSystemMessage(Component.literal("✖ 상대방이 이미 다른 교환을 진행 중입니다.").withStyle(ChatFormatting.RED));
			return;
		}

		long now = System.currentTimeMillis();
		pendingRequests.put(target.getUUID(), new TradeRequest(
			requester.getUUID(), requester.getName().getString(), target.getUUID(), now + REQUEST_EXPIRE_MS
		));

		requester.sendSystemMessage(Component.literal("✦ [교환] " + target.getName().getString() + "님에게 1:1 교환 요청을 보냈습니다. (60초 유효)")
			.withStyle(ChatFormatting.GOLD));

		Component prompt = Component.empty()
			.append(Component.literal("✦ [1:1 교환] ").withStyle(Style.EMPTY.withColor(0xFACC15).withBold(true)))
			.append(Component.literal(requester.getName().getString() + "님이 교환을 요청했습니다! ").withStyle(Style.EMPTY.withColor(0xF1F5F9)))
			.append(Component.literal("[✔ 수락]").withStyle(Style.EMPTY
				.withColor(0x4ADE80).withBold(true)
				.withClickEvent(new ClickEvent.RunCommand("/교환 수락"))
				.withHoverEvent(new HoverEvent.ShowText(Component.literal("클릭하여 1:1 안전 교환 시작")))))
			.append(Component.literal(" "))
			.append(Component.literal("[✖ 거절]").withStyle(Style.EMPTY
				.withColor(0xF87171).withBold(true)
				.withClickEvent(new ClickEvent.RunCommand("/교환 거절"))
				.withHoverEvent(new HoverEvent.ShowText(Component.literal("클릭하여 교환 요청 거절")))));
		target.sendSystemMessage(prompt);
		UiTheme.playPrivateSound(target, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.5f, 1.3f);
	}

	public void acceptTrade(ServerPlayer target) {
		TradeRequest req = pendingRequests.remove(target.getUUID());
		if (req == null || req.expiresAt() < System.currentTimeMillis()) {
			target.sendSystemMessage(Component.literal("✖ 유효한 교환 요청이 없습니다.").withStyle(ChatFormatting.RED));
			return;
		}
		MinecraftServer server = target.level().getServer();
		ServerPlayer requester = server == null ? null : server.getPlayerList().getPlayer(req.requesterUuid());
		if (requester == null || requester.isRemoved() || !requester.isAlive()) {
			target.sendSystemMessage(Component.literal("✖ 요청한 플레이어가 오프라인이거나 교환할 수 없는 상태입니다.").withStyle(ChatFormatting.RED));
			return;
		}
		if (combat.isInCombat(target.getUUID()) || combat.isInCombat(requester.getUUID())) {
			target.sendSystemMessage(Component.literal("✖ 전투 중에는 교환을 시작할 수 없습니다.").withStyle(ChatFormatting.RED));
			return;
		}
		if (activeSessions.containsKey(target.getUUID()) || activeSessions.containsKey(requester.getUUID())) {
			target.sendSystemMessage(Component.literal("✖ 이미 진행 중인 교환이 있습니다.").withStyle(ChatFormatting.RED));
			return;
		}

		TradeSession session = new TradeSession(requester, target);
		activeSessions.put(requester.getUUID(), session);
		activeSessions.put(target.getUUID(), session);
		session.openMenus();
	}

	public void declineTrade(ServerPlayer target) {
		TradeRequest req = pendingRequests.remove(target.getUUID());
		if (req == null) {
			target.sendSystemMessage(Component.literal("✦ 거절할 교환 요청이 없습니다.").withStyle(ChatFormatting.YELLOW));
			return;
		}
		target.sendSystemMessage(Component.literal("✦ " + req.requesterName() + "님의 교환 요청을 거절했습니다.").withStyle(ChatFormatting.YELLOW));
		MinecraftServer server = target.level().getServer();
		if (server != null) {
			ServerPlayer requester = server.getPlayerList().getPlayer(req.requesterUuid());
			if (requester != null) {
				requester.sendSystemMessage(Component.literal("✖ " + target.getName().getString() + "님이 교환 요청을 거절했습니다.").withStyle(ChatFormatting.RED));
			}
		}
	}

	public void tick(MinecraftServer server) {
		if (activeSessions.isEmpty()) return;
		Set<TradeSession> unique = new HashSet<>(activeSessions.values());
		for (TradeSession session : unique) {
			if (session.finalized.get()) continue;
			if (!session.isBothValid()) {
				cancelSession(session, "플레이어 상태 변경으로 교환이 취소되었습니다.");
				continue;
			}
			if (session.confirmA && session.confirmB) {
				if (session.countdownTicks > 0) {
					int prevSec = (session.countdownTicks + 19) / 20;
					session.countdownTicks--;
					int curSec = (session.countdownTicks + 19) / 20;
					if (session.countdownTicks == 0) {
						commitTrade(session);
					} else if (curSec != prevSec) {
						session.playSoundBoth(SoundEvents.NOTE_BLOCK_HAT.value(), 0.6f, 1.0f + (3 - curSec) * 0.15f);
						session.refreshBoth();
					}
				}
			}
		}
	}

	public void cancelForPlayer(ServerPlayer player, String reason) {
		if (player == null) return;
		pendingRequests.remove(player.getUUID());
		TradeSession session = activeSessions.get(player.getUUID());
		if (session != null) {
			cancelSession(session, reason);
		}
	}

	public void cancelAllOnShutdown() {
		pendingRequests.clear();
		Set<TradeSession> unique = new HashSet<>(activeSessions.values());
		for (TradeSession session : unique) {
			cancelSession(session, "서버 종료로 인해 교환이 안전하게 취소되었습니다.");
		}
		activeSessions.clear();
	}

	private void cancelSession(TradeSession session, String reason) {
		if (!session.finalized.compareAndSet(false, true)) return;
		activeSessions.remove(session.uuidA, session);
		activeSessions.remove(session.uuidB, session);

		returnItemsToOwner(session.playerA, session.uuidA, session.itemsA, session.registries, "1:1 교환 취소 반환");
		returnItemsToOwner(session.playerB, session.uuidB, session.itemsB, session.registries, "1:1 교환 취소 반환");

		closeIfOpen(session.playerA, session.menuA);
		closeIfOpen(session.playerB, session.menuB);

		sendIfOnline(session.playerA, Component.literal("✖ [교환 취소] " + reason).withStyle(ChatFormatting.YELLOW));
		sendIfOnline(session.playerB, Component.literal("✖ [교환 취소] " + reason).withStyle(ChatFormatting.YELLOW));
	}

	private void commitTrade(TradeSession session) {
		if (!session.finalized.compareAndSet(false, true)) return;
		activeSessions.remove(session.uuidA, session);
		activeSessions.remove(session.uuidB, session);

		if (!session.isBothValid()) {
			returnItemsToOwner(session.playerA, session.uuidA, session.itemsA, session.registries, "1:1 교환 실패 반환");
			returnItemsToOwner(session.playerB, session.uuidB, session.itemsB, session.registries, "1:1 교환 실패 반환");
			closeIfOpen(session.playerA, session.menuA);
			closeIfOpen(session.playerB, session.menuB);
			return;
		}

		// Atomic SQLite coin settlement
		long coinsA = session.coinsA;
		long coinsB = session.coinsB;
		if (coinsA > 0 || coinsB > 0) {
			String err = db.inTransaction(conn -> {
				economy.ensureAccountInternal(conn, session.uuidA, session.nameA);
				economy.ensureAccountInternal(conn, session.uuidB, session.nameB);
				long balA = economy.getBalanceInternal(conn, session.uuidA);
				long balB = economy.getBalanceInternal(conn, session.uuidB);
				if (balA < coinsA) {
					return session.nameA + "님의 잔액이 부족하여 교환이 취소되었습니다.";
				}
				if (balB < coinsB) {
					return session.nameB + "님의 잔액이 부족하여 교환이 취소되었습니다.";
				}
				long newBalA = balA - coinsA + coinsB;
				long newBalB = balB - coinsB + coinsA;
				economy.updateBalanceInternal(conn, session.uuidA, newBalA);
				economy.updateBalanceInternal(conn, session.uuidB, newBalB);
				if (coinsA > 0) {
					economy.auditInternal(conn, session.uuidA.toString(), session.uuidB.toString(), "TRADE", coinsA,
						session.nameA + " -> " + session.nameB);
				}
				if (coinsB > 0) {
					economy.auditInternal(conn, session.uuidB.toString(), session.uuidA.toString(), "TRADE", coinsB,
						session.nameB + " -> " + session.nameA);
				}
				return null;
			});

			if (err != null) {
				returnItemsToOwner(session.playerA, session.uuidA, session.itemsA, session.registries, "1:1 교환 잔액 부족 반환");
				returnItemsToOwner(session.playerB, session.uuidB, session.itemsB, session.registries, "1:1 교환 잔액 부족 반환");
				closeIfOpen(session.playerA, session.menuA);
				closeIfOpen(session.playerB, session.menuB);
				sendIfOnline(session.playerA, Component.literal("✖ [교환 실패] " + err).withStyle(ChatFormatting.RED));
				sendIfOnline(session.playerB, Component.literal("✖ [교환 실패] " + err).withStyle(ChatFormatting.RED));
				return;
			}
		}

		// Deliver exchanged items (overflow goes safely to AuctionService mailbox)
		int mailA = deliverItems(session.playerA, session.uuidA, session.itemsB, session.registries, "1:1 교환 수령 (" + session.nameB + ")");
		int mailB = deliverItems(session.playerB, session.uuidB, session.itemsA, session.registries, "1:1 교환 수령 (" + session.nameA + ")");

		closeIfOpen(session.playerA, session.menuA);
		closeIfOpen(session.playerB, session.menuB);

		session.playSoundBoth(SoundEvents.PLAYER_LEVELUP, 0.8f, 1.25f);
		sendIfOnline(session.playerA, Component.literal("✔ [교환 완료] " + session.nameB + "님과의 1:1 교환이 성공적으로 완료되었습니다!"
			+ (mailA > 0 ? " (인벤토리 초과 " + mailA + "건은 /우편함 보관)" : "")).withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD));
		sendIfOnline(session.playerB, Component.literal("✔ [교환 완료] " + session.nameA + "님과의 1:1 교환이 성공적으로 완료되었습니다!"
			+ (mailB > 0 ? " (인벤토리 초과 " + mailB + "건은 /우편함 보관)" : "")).withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD));

		if (sidebar != null) {
			if (!session.playerA.isRemoved()) sidebar.refreshNow(session.playerA);
			if (!session.playerB.isRemoved()) sidebar.refreshNow(session.playerB);
		}
	}

	private void returnItemsToOwner(ServerPlayer owner, UUID ownerUuid, ItemStack[] escrow, HolderLookup.Provider registries, String reason) {
		deliverItems(owner, ownerUuid, escrow, registries, reason);
	}

	private int deliverItems(ServerPlayer recipient, UUID recipientUuid, ItemStack[] items, HolderLookup.Provider registries, String mailReason) {
		int mailed = 0;
		for (int i = 0; i < items.length; i++) {
			ItemStack stack = items[i];
			items[i] = ItemStack.EMPTY;
			if (stack == null || stack.isEmpty()) continue;
			if (recipient != null && !recipient.isRemoved() && recipient.isAlive()) {
				ItemStack copy = stack.copy();
				if (recipient.getInventory().add(copy) && copy.isEmpty()) {
					continue;
				}
				if (!copy.isEmpty()) {
					depositOverflow(recipientUuid, copy, registries, mailReason);
					mailed++;
				}
			} else {
				depositOverflow(recipientUuid, stack, registries, mailReason);
				mailed++;
			}
		}
		return mailed;
	}

	private void depositOverflow(UUID ownerUuid, ItemStack stack, HolderLookup.Provider registries, String reason) {
		String itemId = ItemCodecHelper.itemIdOf(stack);
		String itemName = stack.getHoverName().getString();
		String snbt = ItemCodecHelper.encode(stack, registries);
		auction.depositToMail(ownerUuid, itemId, itemName, stack.getCount(), snbt, reason);
	}

	private static void closeIfOpen(ServerPlayer player, TradeMenu menu) {
		if (player != null && !player.isRemoved() && menu != null && player.containerMenu == menu) {
			player.closeContainer();
		}
	}

	private static void sendIfOnline(ServerPlayer player, Component msg) {
		if (player != null && !player.isRemoved()) {
			player.sendSystemMessage(msg);
		}
	}

	private static int indexOfSlot(int[] table, int slotIndex) {
		for (int i = 0; i < table.length; i++) {
			if (table[i] == slotIndex) return i;
		}
		return -1;
	}

	// =========================================================================
	// Inner TradeSession & Dual-View TradeMenu
	// =========================================================================

	private final class TradeSession {
		final ServerPlayer playerA;
		final ServerPlayer playerB;
		final UUID uuidA;
		final UUID uuidB;
		final String nameA;
		final String nameB;
		final HolderLookup.Provider registries;

		final ItemStack[] itemsA = new ItemStack[12];
		final ItemStack[] itemsB = new ItemStack[12];
		long coinsA = 0L;
		long coinsB = 0L;
		boolean confirmA = false;
		boolean confirmB = false;
		int countdownTicks = 0;
		final AtomicBoolean finalized = new AtomicBoolean(false);

		TradeMenu menuA;
		TradeMenu menuB;

		TradeSession(ServerPlayer a, ServerPlayer b) {
			this.playerA = a;
			this.playerB = b;
			this.uuidA = a.getUUID();
			this.uuidB = b.getUUID();
			this.nameA = a.getName().getString();
			this.nameB = b.getName().getString();
			this.registries = a.level().registryAccess();
			for (int i = 0; i < 12; i++) {
				itemsA[i] = ItemStack.EMPTY;
				itemsB[i] = ItemStack.EMPTY;
			}
		}

		boolean isBothValid() {
			return playerA != null && playerB != null
				&& !playerA.isRemoved() && !playerB.isRemoved()
				&& playerA.isAlive() && playerB.isAlive()
				&& !combat.isInCombat(uuidA) && !combat.isInCombat(uuidB);
		}

		void openMenus() {
			openFor(playerA, true);
			openFor(playerB, false);
			refreshBoth();
		}

		private void openFor(ServerPlayer viewer, boolean isSideA) {
			String partnerName = isSideA ? nameB : nameA;
			boolean rp = settings.get(viewer.getUUID()).resourcePackUi();
			Component title = UiTheme.containerTitle(UiTheme.GUI_TRADE, "1:1 교환 · " + partnerName, rp);
			SimpleContainer container = new SimpleContainer(54);
			viewer.openMenu(new MenuProvider() {
				@Override
				public Component getDisplayName() {
					return title;
				}

				@Override
				public AbstractContainerMenu createMenu(int syncId, Inventory playerInv, Player p) {
					TradeMenu menu = new TradeMenu(syncId, playerInv, container, TradeSession.this, isSideA);
					if (isSideA) {
						menuA = menu;
					} else {
						menuB = menu;
					}
					return menu;
				}
			});
		}

		void resetConfirmations() {
			boolean hadConfirm = confirmA || confirmB || countdownTicks > 0;
			confirmA = false;
			confirmB = false;
			countdownTicks = 0;
			if (hadConfirm) {
				playSoundBoth(SoundEvents.VILLAGER_NO, 0.5f, 1.1f);
			}
		}

		void toggleConfirm(boolean isSideA) {
			if (isSideA) {
				confirmA = !confirmA;
			} else {
				confirmB = !confirmB;
			}
			if (confirmA && confirmB) {
				countdownTicks = COUNTDOWN_TICKS;
				playSoundBoth(SoundEvents.NOTE_BLOCK_PLING.value(), 0.7f, 1.3f);
			} else {
				countdownTicks = 0;
				playSoundBoth(SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.1f);
			}
			refreshBoth();
		}

		void adjustCoins(boolean isSideA, long delta, boolean reset) {
			ServerPlayer actor = isSideA ? playerA : playerB;
			long bal = economy.getBalance(actor.getUUID());
			long current = isSideA ? coinsA : coinsB;
			long next = reset ? 0L : Math.max(0L, Math.min(bal, current + delta));
			if (next == current) {
				if (!reset && delta > 0 && current >= bal) {
					actor.sendSystemMessage(Component.literal("✖ 보유 잔액(" + EconomyService.formatMoney(bal) + ")을 초과하여 제안할 수 없습니다.").withStyle(ChatFormatting.RED));
				}
				return;
			}
			if (isSideA) {
				coinsA = next;
			} else {
				coinsB = next;
			}
			resetConfirmations();
			UiTheme.playPrivateSound(actor, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.45f, 1.3f);
			refreshBoth();
		}

		void refreshBoth() {
			if (menuA != null) menuA.render();
			if (menuB != null) menuB.render();
		}

		void playSoundBoth(net.minecraft.sounds.SoundEvent sound, float vol, float pitch) {
			if (!playerA.isRemoved()) UiTheme.playPrivateSound(playerA, sound, vol, pitch);
			if (!playerB.isRemoved()) UiTheme.playPrivateSound(playerB, sound, vol, pitch);
		}
	}

	private final class TradeMenu extends ChestMenu {
		private final SimpleContainer view;
		private final TradeSession session;
		private final boolean isSideA;

		TradeMenu(int syncId, Inventory playerInv, SimpleContainer view, TradeSession session, boolean isSideA) {
			super(MenuType.GENERIC_9x6, syncId, playerInv, view, 6);
			this.view = view;
			this.session = session;
			this.isSideA = isSideA;
		}

		private ItemStack[] myItems() {
			return isSideA ? session.itemsA : session.itemsB;
		}

		private ItemStack[] partnerItems() {
			return isSideA ? session.itemsB : session.itemsA;
		}

		private long myCoins() {
			return isSideA ? session.coinsA : session.coinsB;
		}

		private long partnerCoins() {
			return isSideA ? session.coinsB : session.coinsA;
		}

		private boolean myConfirm() {
			return isSideA ? session.confirmA : session.confirmB;
		}

		private boolean partnerConfirm() {
			return isSideA ? session.confirmB : session.confirmA;
		}

		private ServerPlayer me() {
			return isSideA ? session.playerA : session.playerB;
		}

		private String myName() {
			return isSideA ? session.nameA : session.nameB;
		}

		private String partnerName() {
			return isSideA ? session.nameB : session.nameA;
		}

		void render() {
			boolean rp = settings.get(me().getUUID()).resourcePackUi();
			long myBal = economy.getBalance(me().getUUID());

			// Clear all 54 slots first
			for (int i = 0; i < 54; i++) {
				view.setItem(i, ItemStack.EMPTY);
			}

			// Row 0 headers (wideHitbox preserves baked "★ 내 교환품" / "코인" / "★ 상대 교환품" labels)
			ItemStack myHeader = UiTheme.wideHitbox("내 제안 · " + myName(), 0x4ADE80, List.of(
				UiTheme.kvLine("제안 금액", EconomyService.formatMoney(myCoins()), 0xFACC15),
				UiTheme.kvLine("내 보유 잔액", EconomyService.formatMoney(myBal), 0x5EEAD4),
				UiTheme.line("인벤토리 아이템을 클릭하여 등록하세요.", 0xCBD5E1)
			), rp, Items.EMERALD);
			for (int s = 0; s <= 3; s++) {
				view.setItem(s, s == 0 ? myHeader : myHeader.copy());
			}

			view.setItem(4, UiTheme.wideHitbox("안전 1:1 교환 안내", 0xFACC15, List.of(
				UiTheme.line("• 내 인벤토리 클릭: 왼쪽 칸에 아이템 등록", 0xCBD5E1),
				UiTheme.line("• 왼쪽 등록 칸 클릭: 인벤토리로 회수", 0xCBD5E1),
				UiTheme.line("• 조건 변경 시 양쪽 수락이 자동 해제됩니다.", 0xF87171)
			), rp, Items.BOOK));

			ItemStack partnerHeader = UiTheme.wideHitbox("상대 제안 · " + partnerName(), 0x67E8F9, List.of(
				UiTheme.kvLine("상대 제안 금액", EconomyService.formatMoney(partnerCoins()), 0xFACC15),
				UiTheme.kvLine("상대 수락 상태", partnerConfirm() ? "✔ 수락 완료" : "대기 중", partnerConfirm() ? 0x4ADE80 : 0x94A3B8)
			), rp, Items.PLAYER_HEAD);
			for (int s = 5; s <= 8; s++) {
				view.setItem(s, s == 5 ? partnerHeader : partnerHeader.copy());
			}

			// Left 12 slots: MY items
			ItemStack[] mine = myItems();
			for (int i = 0; i < 12; i++) {
				view.setItem(LEFT_SLOTS[i], mine[i].isEmpty() ? ItemStack.EMPTY : mine[i].copy());
			}

			// Right 12 slots: PARTNER items (read-only)
			ItemStack[] theirs = partnerItems();
			for (int i = 0; i < 12; i++) {
				view.setItem(RIGHT_SLOTS[i], theirs[i].isEmpty() ? ItemStack.EMPTY : theirs[i].copy());
			}

			// Col 4 coin controls (13, 22, 31)
			view.setItem(13, UiTheme.itemCard(new ItemStack(Items.GOLD_NUGGET), "코인 ±100 달빛", 0xFACC15, List.of(
				UiTheme.kvLine("현재 내 제안", EconomyService.formatMoney(myCoins()), 0x4ADE80),
				UiTheme.line("▸ 좌클릭: +100 달빛", 0x4ADE80),
				UiTheme.line("▸ 우클릭: -100 달빛", 0xF87171)
			)));
			view.setItem(22, UiTheme.itemCard(new ItemStack(Items.GOLD_INGOT), "코인 +1,000 / +10,000", 0xFACC15, List.of(
				UiTheme.kvLine("현재 내 제안", EconomyService.formatMoney(myCoins()), 0x4ADE80),
				UiTheme.line("▸ 좌클릭: +1,000 달빛", 0x4ADE80),
				UiTheme.line("▸ 우클릭: +10,000 달빛", 0xFACC15),
				UiTheme.line("▸ Shift+우클릭: -1,000 달빛", 0xF87171)
			)));
			view.setItem(31, UiTheme.itemCard(new ItemStack(Items.GOLD_BLOCK), "코인 제안 초기화 (0)", 0xF87171, List.of(
				UiTheme.kvLine("현재 내 제안", EconomyService.formatMoney(myCoins()), 0xFACC15),
				UiTheme.line("▸ 클릭하여 0 달빛으로 초기화", 0xF87171)
			)));

			// Row 5 controls: 45..46 MY confirm (45 icon + 46 wideHitbox over "확정"), 47 cancel, 49 countdown, 51..52 PARTNER confirm
			String myConfirmTitle = myConfirm() ? "✔ 내 교환 수락 완료 (클릭해 해제)" : "✦ 교환 수락하기";
			int myConfirmRgb = myConfirm() ? 0x4ADE80 : 0xFACC15;
			List<Component> myConfirmLore = List.of(
				UiTheme.line(myConfirm() ? "상대방도 수락하면 3초 카운트다운이 시작됩니다." : "아이템과 금액을 확인한 뒤 클릭하세요.", 0xCBD5E1)
			);
			view.setItem(45, UiTheme.iconButton(
				myConfirm() ? "icon_accept" : "icon_rank", myConfirmTitle, myConfirmRgb, myConfirmLore,
				rp, myConfirm() ? Items.EMERALD : Items.GOLD_INGOT
			));
			view.setItem(46, UiTheme.wideHitbox(myConfirmTitle, myConfirmRgb, myConfirmLore, rp, myConfirm() ? Items.EMERALD : Items.GOLD_INGOT));

			view.setItem(47, UiTheme.iconButton("icon_decline", "교환 취소", 0xF87171, List.of(
				UiTheme.line("모든 아이템을 반환하고 교환을 즉시 취소합니다.", 0xCBD5E1)
			), rp, Items.BARRIER));

			if (session.confirmA && session.confirmB && session.countdownTicks > 0) {
				int sec = Math.max(1, (session.countdownTicks + 19) / 20);
				ItemStack cd = new ItemStack(Items.CLOCK, sec);
				view.setItem(49, UiTheme.itemCard(cd, "교환 확정까지 " + sec + "초...", 0x4ADE80, List.of(
					UiTheme.line("양쪽 모두 수락했습니다! 잠시 후 교환이 완료됩니다.", 0xFACC15)
				)));
			} else {
				view.setItem(49, UiTheme.itemCard(new ItemStack(Items.CLOCK), "수락 대기 중", 0x94A3B8, List.of(
					UiTheme.line("양쪽 모두 수락하면 3초 후 교환이 체결됩니다.", 0xCBD5E1)
				)));
			}

			String partnerTitle = partnerConfirm() ? "✔ " + partnerName() + " 수락 완료" : "⏳ " + partnerName() + " 대기 중";
			int partnerRgb = partnerConfirm() ? 0x4ADE80 : 0x94A3B8;
			List<Component> partnerLore = List.of(UiTheme.line("상대방의 교환 수락 상태입니다.", 0xCBD5E1));
			view.setItem(51, UiTheme.iconButton(
				partnerConfirm() ? "icon_accept" : "icon_settings", partnerTitle, partnerRgb, partnerLore,
				rp, partnerConfirm() ? Items.EMERALD : Items.PAPER
			));
			view.setItem(52, UiTheme.wideHitbox(partnerTitle, partnerRgb, partnerLore, rp, partnerConfirm() ? Items.EMERALD : Items.PAPER));

			this.sendAllDataToRemote();
		}

		@Override
		public boolean stillValid(Player player) {
			return !session.finalized.get() && session.isBothValid();
		}

		@Override
		public ItemStack quickMoveStack(Player player, int index) {
			return ItemStack.EMPTY;
		}

		@Override
		public boolean canTakeItemForPickAll(ItemStack stack, Slot slot) {
			return false;
		}

		@Override
		public void clicked(int slotIndex, int button, ContainerInput input, Player player) {
			if (!(player instanceof ServerPlayer sp)) return;
			if (session.finalized.get()) return;

			// Strict input filtering: PICKUP and QUICK_MOVE only; block SWAP, THROW, CLONE, PICKUP_ALL, QUICK_CRAFT
			if (input != ContainerInput.PICKUP && input != ContainerInput.QUICK_MOVE) {
				this.setCarried(ItemStack.EMPTY);
				this.sendAllDataToRemote();
				return;
			}

			// 1. Player inventory clicks (slots 54..89): deposit into MY first free escrow slot
			if (slotIndex >= 54 && slotIndex < this.slots.size()) {
				Slot invSlot = this.slots.get(slotIndex);
				ItemStack stack = invSlot.getItem();
				if (!stack.isEmpty()) {
					ItemStack[] mine = myItems();
					int freeIdx = -1;
					for (int i = 0; i < mine.length; i++) {
						if (mine[i].isEmpty()) {
							freeIdx = i;
							break;
						}
					}
					if (freeIdx == -1) {
						sp.sendSystemMessage(Component.literal("✖ 교환 슬롯(최대 12칸)이 가득 찼습니다.").withStyle(ChatFormatting.RED));
					} else {
						mine[freeIdx] = stack.copy();
						invSlot.set(ItemStack.EMPTY);
						invSlot.setChanged();
						session.resetConfirmations();
						UiTheme.playPrivateSound(sp, SoundEvents.ITEM_PICKUP, 0.4f, 1.2f);
						session.refreshBoth();
					}
				}
				this.setCarried(ItemStack.EMPTY);
				this.sendAllDataToRemote();
				return;
			}

			// 2. MY escrow slots (LEFT_SLOTS): return item to player inventory
			int leftIdx = indexOfSlot(LEFT_SLOTS, slotIndex);
			if (leftIdx >= 0) {
				ItemStack[] mine = myItems();
				ItemStack offered = mine[leftIdx];
				if (!offered.isEmpty()) {
					ItemStack copy = offered.copy();
					if (sp.getInventory().add(copy) && copy.isEmpty()) {
						mine[leftIdx] = ItemStack.EMPTY;
						session.resetConfirmations();
						UiTheme.playPrivateSound(sp, SoundEvents.ITEM_PICKUP, 0.4f, 0.9f);
						session.refreshBoth();
					} else {
						if (copy.getCount() != offered.getCount()) {
							mine[leftIdx] = copy;
							session.resetConfirmations();
							session.refreshBoth();
						}
						sp.sendSystemMessage(Component.literal("✖ 인벤토리 공간이 부족해 아이템을 회수할 수 없습니다.").withStyle(ChatFormatting.RED));
					}
				}
				this.setCarried(ItemStack.EMPTY);
				this.sendAllDataToRemote();
				return;
			}

			// 3. Coin controls (Col 4: 13, 22, 31)
			if (slotIndex == 13) {
				session.adjustCoins(isSideA, button == 1 ? -100L : 100L, false);
			} else if (slotIndex == 22) {
				if (input == ContainerInput.QUICK_MOVE && button == 1) {
					session.adjustCoins(isSideA, -1_000L, false);
				} else {
					session.adjustCoins(isSideA, button == 1 ? 10_000L : 1_000L, false);
				}
			} else if (slotIndex == 31) {
				session.adjustCoins(isSideA, 0L, true);
			} else if (slotIndex == 45 || slotIndex == 46) {
				session.toggleConfirm(isSideA);
			} else if (slotIndex == 47) {
				cancelSession(session, myName() + "님이 교환을 취소했습니다.");
			}

			this.setCarried(ItemStack.EMPTY);
			this.sendAllDataToRemote();
		}

		@Override
		public void removed(Player player) {
			super.removed(player);
			if (!session.finalized.get()) {
				cancelSession(session, myName() + "님이 교환창을 닫았습니다.");
			}
		}
	}
}
