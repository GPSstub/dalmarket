package kr.dalmarket.ui;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.*;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import java.util.function.BiConsumer;

/** Virtual anvil: server owns all slots; no real item or experience is consumed. */
public final class TextPrompt {
	private TextPrompt() {}
	public static void open(ServerPlayer p, String title, String initial, BiConsumer<ServerPlayer,String> callback) {
		p.openMenu(new MenuProvider() {
			public Component getDisplayName() { return Component.literal(title); }
			public AbstractContainerMenu createMenu(int id, Inventory inv, Player ignored) {
				return new PromptMenu(id,inv,initial,callback);
			}
		});
	}
	private static final class PromptMenu extends AnvilMenu {
		private String value;
		private final BiConsumer<ServerPlayer,String> callback;
		private boolean submitted;
		PromptMenu(int id, Inventory inv, String initial, BiConsumer<ServerPlayer,String> callback) {
			super(id,inv,ContainerLevelAccess.NULL);
			this.callback=callback;
			this.value=initial == null ? "" : initial;
			inputSlots.setItem(0,UiTheme.itemCard(new ItemStack(Items.PAPER), value.isBlank() ? "입력" : value,0xEEEEEE,java.util.List.of()));
			createResult();
		}
		@Override public boolean setItemName(String name) {
			value=name==null ? "" : name.strip();
			createResult();
			return true;
		}
		@Override public void createResult() {
			if(resultSlots!=null) resultSlots.setItem(0,UiTheme.itemCard(new ItemStack(Items.EMERALD),"입력 확인",0x86EFAC,java.util.List.of()));
			broadcastChanges();
		}
		@Override public boolean stillValid(Player p){ return !submitted; }
		@Override public ItemStack quickMoveStack(Player p,int slot){ return ItemStack.EMPTY; }
		@Override public void clicked(int slot,int button,ContainerInput input,Player player){
			if(slot==2 && input==ContainerInput.PICKUP && button==0 && !submitted && player instanceof ServerPlayer p){
				submitted=true;
				String result=value==null ? "" : value.strip();
				p.closeContainer();
				callback.accept(p,result);
			} else if(player instanceof ServerPlayer) sendAllDataToRemote();
		}
		@Override public void removed(Player p) {
			inputSlots.clearContent();
			resultSlots.clearContent();
			super.removed(p);
		}
	}
}
