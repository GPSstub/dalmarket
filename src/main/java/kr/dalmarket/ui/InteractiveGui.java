package kr.dalmarket.ui;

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
import net.minecraft.world.item.ItemStack;

import java.util.HashMap;
import java.util.Map;

/**
 * Dupe-proof server-side interactive ChestMenu supporting 3-row (27) and 6-row (54) layouts.
 * Blocks item extraction/insertion and routes slot clicks to typed button handlers.
 */
public final class InteractiveGui {
	@FunctionalInterface
	public interface ClickHandler {
		void onClick(ServerPlayer player, int button, ContainerInput input);
	}

	private final int rows;
	private final Component title;
	private boolean themedCards;
	InteractiveGui themedCards(boolean enabled) { themedCards=enabled; return this; }
	boolean themedCards() { return themedCards; }
	private final SimpleContainer container;
	private final Map<Integer, ClickHandler> handlers = new HashMap<>();
	private String screenKey;

	public InteractiveGui(int rows, Component title) {
		if (rows != 3 && rows != 6) {
			throw new IllegalArgumentException("Only 3-row or 6-row GUIs are supported");
		}
		this.rows = rows;
		this.title = title;
		this.container = new SimpleContainer(rows * 9);
	}

	public InteractiveGui withKey(String screenKey) {
		this.screenKey = screenKey;
		return this;
	}

	public InteractiveGui setButton(int slot, ItemStack display, ClickHandler handler) {
		if (slot >= 0 && slot < container.getContainerSize()) {
			container.setItem(slot, display);
			if (handler != null) {
				handlers.put(slot, handler);
			}
		}
		return this;
	}

	/**
	 * Registers a multi-slot wide button spanning [r0..r1] x [c0..c1].
	 * Clicking any slot inside the card triggers the same handler.
	 */
	public InteractiveGui setWideButton(int r0, int c0, int r1, int c1, ItemStack display, ClickHandler handler) {
		for (int r = r0; r <= r1; r++) {
			for (int c = c0; c <= c1; c++) {
				int slot = r * 9 + c;
				if (slot >= 0 && slot < container.getContainerSize()) {
					container.setItem(slot, display.copy());
					if (handler != null) {
						handlers.put(slot, handler);
					}
				}
			}
		}
		return this;
	}

	public InteractiveGui setDisplay(int slot, ItemStack display) {
		if (slot >= 0 && slot < container.getContainerSize()) {
			container.setItem(slot, display);
		}
		return this;
	}

	public void open(ServerPlayer player) {
		player.openMenu(new MenuProvider() {
			@Override
			public Component getDisplayName() {
				return title;
			}

			@Override
			public AbstractContainerMenu createMenu(int syncId, Inventory playerInv, Player p) {
				MenuType<?> type = rows == 6 ? MenuType.GENERIC_9x6 : MenuType.GENERIC_9x3;
				return new LockedChestMenu(type, syncId, playerInv, container, rows, screenKey, handlers);
			}
		});
	}

	/**
	 * Refreshes slots and handlers in-place if the player already has this same screen open,
	 * preventing Minecraft's client from resetting the mouse cursor to the center of the screen!
	 */
	public void openOrRefresh(ServerPlayer player) {
		if (screenKey != null && player.containerMenu instanceof LockedChestMenu existing && existing.matches(screenKey, rows)) {
			existing.refreshInPlace(container, handlers);
			return;
		}
		open(player);
	}

	private static final class LockedChestMenu extends ChestMenu {
		private final int rows;
		private final int guiSlots;
		private final String screenKey;
		private final SimpleContainer backingContainer;
		private final Map<Integer, ClickHandler> handlers;

		LockedChestMenu(MenuType<?> type, int syncId, Inventory playerInv, SimpleContainer container,
		                int rows, String screenKey, Map<Integer, ClickHandler> handlers) {
			super(type, syncId, playerInv, container, rows);
			this.rows = rows;
			this.guiSlots = rows * 9;
			this.screenKey = screenKey;
			this.backingContainer = container;
			this.handlers = new HashMap<>(handlers);
		}

		boolean matches(String key, int expectedRows) {
			return this.screenKey != null && this.screenKey.equals(key) && this.rows == expectedRows;
		}

		void refreshInPlace(SimpleContainer nextContainer, Map<Integer, ClickHandler> nextHandlers) {
			for (int i = 0; i < guiSlots; i++) {
				ItemStack item = i < nextContainer.getContainerSize() ? nextContainer.getItem(i) : ItemStack.EMPTY;
				backingContainer.setItem(i, item.copy());
			}
			handlers.clear();
			handlers.putAll(nextHandlers);
			this.setCarried(ItemStack.EMPTY);
			this.sendAllDataToRemote();
		}

		@Override
		public boolean stillValid(Player player) {
			return true;
		}

		@Override
		public ItemStack quickMoveStack(Player player, int index) {
			return ItemStack.EMPTY;
		}

		@Override
		public void clicked(int slotIndex, int button, ContainerInput input, Player player) {
			// Prevent any cursor/inventory manipulation inside our virtual GUI
			if (player instanceof ServerPlayer sp) {
				if (slotIndex >= 0 && slotIndex < guiSlots) {
					ClickHandler handler = handlers.get(slotIndex);
					if (handler != null && (input == ContainerInput.PICKUP || input == ContainerInput.QUICK_MOVE)) {
						UiTheme.playPrivateSound(sp, SoundEvents.UI_BUTTON_CLICK, 0.45f, 1.1f);
						handler.onClick(sp, button, input);
					}
				}
				// Only re-sync if this menu is still the player's active containerMenu
				if (sp.containerMenu == this) {
					this.setCarried(ItemStack.EMPTY);
					this.sendAllDataToRemote();
				}
			}
		}
	}
}

