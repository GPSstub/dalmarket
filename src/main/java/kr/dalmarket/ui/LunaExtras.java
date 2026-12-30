package kr.dalmarket.ui;

import kr.dalmarket.db.DatabaseManager;
import kr.dalmarket.economy.AuctionService;
import kr.dalmarket.social.GuildService;
import java.sql.*;
import java.util.*;

/** Persistent additions to the Luna interface, using the existing SQLite transaction lock. */
public final class LunaExtras {
	private final DatabaseManager db;
	private final AuctionService auction;
	public LunaExtras(DatabaseManager db,AuctionService auction){this.db=db;this.auction=auction;}
	public record PlayerRef(UUID uuid,String name){}
	public record Fight(String opponent,boolean won,long fameDelta){}
	public record FightStats(int wins,int losses,int bestStreak){}
	public record GuildOptions(boolean openJoin,String withdrawRole){}
	public record GuildItem(int slot,String id,String name,int count,String snbt){}
	public record GuildLog(String actor,String action,String itemName,int count){}
	public record JoinRequest(UUID uuid,String name){}
	public List<PlayerRef> players(String name,int limit){
		return db.inTransaction(c->{List<PlayerRef> out=new ArrayList<>();try(var q=c.prepareStatement("SELECT uuid,name FROM accounts WHERE instr(lower(name),lower(?))>0 ORDER BY name LIMIT ?")){q.setString(1,name==null?"":name);q.setInt(2,limit);try(var r=q.executeQuery()){while(r.next())out.add(new PlayerRef(UUID.fromString(r.getString(1)),r.getString(2)));}}return out;});
	}
	public void recordPvp(UUID killer,String killerName,UUID victim,String victimName,long gain,long loss){
		db.inTransactionVoid(c->{try(var q=c.prepareStatement("INSERT INTO luna_pvp_history(player_uuid,opponent,won,fame_delta,at) VALUES(?,?,?,?,?)")){
			for(int i=0;i<2;i++){q.setString(1,(i==0?killer:victim).toString());q.setString(2,i==0?victimName:killerName);q.setInt(3,i==0?1:0);q.setLong(4,i==0?gain:-loss);q.setLong(5,System.currentTimeMillis());q.addBatch();}q.executeBatch();
		}});
	}
	public List<Fight> combatHistory(UUID owner,int n){
		return db.inTransaction(c->{List<Fight> a=new ArrayList<>();try(var q=c.prepareStatement("SELECT opponent,won,fame_delta FROM luna_pvp_history WHERE player_uuid=? ORDER BY id DESC LIMIT ?")){q.setString(1,owner.toString());q.setInt(2,n);try(var r=q.executeQuery()){while(r.next())a.add(new Fight(r.getString(1),r.getInt(2)!=0,r.getLong(3)));}}return a;});
	}
	public FightStats combatStats(UUID owner){
		return db.inTransaction(c->{int w=0,l=0,best=0,streak=0;try(var q=c.prepareStatement("SELECT won FROM luna_pvp_history WHERE player_uuid=? ORDER BY id")){q.setString(1,owner.toString());try(var r=q.executeQuery()){while(r.next()){if(r.getInt(1)!=0){w++;best=Math.max(best,++streak);}else{l++;streak=0;}}}}return new FightStats(w,l,best);});
	}
	private GuildOptions options(Connection c,long guild) throws SQLException{
		try(var q=c.prepareStatement("SELECT open_join,withdraw_role FROM luna_guild_options WHERE guild_id=?")){q.setLong(1,guild);try(var r=q.executeQuery()){if(r.next())return new GuildOptions(r.getInt(1)!=0,r.getString(2));}}
		return new GuildOptions(false,"MEMBER");
	}
	public GuildOptions guildOptions(long guild){return db.inTransaction(c->options(c,guild));}
	private String role(Connection c,long guild,UUID uuid) throws SQLException{
		try(var q=c.prepareStatement("SELECT role FROM guild_members WHERE guild_id=? AND uuid=?")){q.setLong(1,guild);q.setString(2,uuid.toString());try(var r=q.executeQuery()){return r.next()?r.getString(1):null;}}
	}
	public boolean setOptions(long guild,UUID actor,boolean open,String role){
		if(!Set.of("MEMBER","KNIGHT","LEADER").contains(role))return false;
		return db.inTransaction(c->{if(!"LEADER".equals(role(c,guild,actor)))return false;try(var q=c.prepareStatement("INSERT INTO luna_guild_options(guild_id,open_join,withdraw_role) VALUES(?,?,?) ON CONFLICT(guild_id) DO UPDATE SET open_join=excluded.open_join,withdraw_role=excluded.withdraw_role")){q.setLong(1,guild);q.setInt(2,open?1:0);q.setString(3,role);q.executeUpdate();}return true;});
	}
	private boolean join(Connection c,long guild,UUID uuid,String name) throws SQLException{
		int count;try(var q=c.prepareStatement("SELECT COUNT(*) FROM guild_members WHERE guild_id=?")){q.setLong(1,guild);try(var r=q.executeQuery()){r.next();count=r.getInt(1);}}
		if(count>=GuildService.MAX_MEMBERS)return false;
		try(var q=c.prepareStatement("INSERT OR IGNORE INTO guild_members(uuid,name,guild_id,role,contribution,joined_at) SELECT ?,?,id,'MEMBER',0,? FROM guilds WHERE id=?")){
			q.setString(1,uuid.toString());q.setString(2,name);q.setLong(3,System.currentTimeMillis());q.setLong(4,guild);if(q.executeUpdate()!=1)return false;
		}
		try(var q=c.prepareStatement("DELETE FROM luna_guild_requests WHERE player_uuid=?")){q.setString(1,uuid.toString());q.executeUpdate();}
		return true;
	}
	public String applyToGuild(long guild,UUID uuid,String name){
		return db.inTransaction(c->{
			try(var q=c.prepareStatement("SELECT 1 FROM guild_members WHERE uuid=?")){q.setString(1,uuid.toString());try(var r=q.executeQuery()){if(r.next())return "이미 길드에 소속되어 있습니다.";}}
			if(options(c,guild).openJoin())return join(c,guild,uuid,name)?"길드에 가입했습니다.":"가입 실패 (정원 또는 길드 상태 확인)";
			try(var q=c.prepareStatement("INSERT OR IGNORE INTO luna_guild_requests(guild_id,player_uuid,player_name,at) SELECT id,?,?,? FROM guilds WHERE id=?")){q.setString(1,uuid.toString());q.setString(2,name);q.setLong(3,System.currentTimeMillis());q.setLong(4,guild);return q.executeUpdate()==1?"가입 신청 완료":"신청이 이미 존재하거나 길드가 없습니다.";}
		});
	}
	public List<JoinRequest> applications(long guild){
		return db.inTransaction(c->{List<JoinRequest> a=new ArrayList<>();try(var q=c.prepareStatement("SELECT player_uuid,player_name FROM luna_guild_requests WHERE guild_id=? ORDER BY at")){q.setLong(1,guild);try(var r=q.executeQuery()){while(r.next())a.add(new JoinRequest(UUID.fromString(r.getString(1)),r.getString(2)));}}return a;});
	}
	public boolean handleApplication(long guild,UUID actor,UUID applicant,boolean accept){
		return db.inTransaction(c->{if(!"LEADER".equals(role(c,guild,actor)))return false;String name=null;try(var q=c.prepareStatement("SELECT player_name FROM luna_guild_requests WHERE guild_id=? AND player_uuid=?")){q.setLong(1,guild);q.setString(2,applicant.toString());try(var r=q.executeQuery()){if(r.next())name=r.getString(1);}}
			if(name==null)return false;if(accept&&!join(c,guild,applicant,name))return false;
			try(var q=c.prepareStatement("DELETE FROM luna_guild_requests WHERE guild_id=? AND player_uuid=?")){q.setLong(1,guild);q.setString(2,applicant.toString());q.executeUpdate();}return true;});
	}
	public int guildCapacity(int level){return 54*(1+Math.min(4,Math.max(0,(level-1)/5)));}
	public List<GuildItem> guildItems(long guild){
		return db.inTransaction(c->{List<GuildItem> a=new ArrayList<>();try(var q=c.prepareStatement("SELECT slot,item_id,item_name,item_count,snbt FROM luna_guild_items WHERE guild_id=? ORDER BY slot")){q.setLong(1,guild);try(var r=q.executeQuery()){while(r.next())a.add(new GuildItem(r.getInt(1),r.getString(2),r.getString(3),r.getInt(4),r.getString(5)));}}return a;});
	}
	private void log(Connection c,long guild,String actor,String action,String item,int count)throws SQLException{
		try(var q=c.prepareStatement("INSERT INTO luna_guild_item_log(guild_id,actor,action,item_name,item_count,at) VALUES(?,?,?,?,?,?)")){q.setLong(1,guild);q.setString(2,actor);q.setString(3,action);q.setString(4,item);q.setInt(5,count);q.setLong(6,System.currentTimeMillis());q.executeUpdate();}
	}
	public List<GuildLog> guildLog(long guild){
		return db.inTransaction(c->{List<GuildLog> a=new ArrayList<>();try(var q=c.prepareStatement("SELECT actor,action,item_name,item_count FROM luna_guild_item_log WHERE guild_id=? ORDER BY id DESC LIMIT 30")){q.setLong(1,guild);try(var r=q.executeQuery()){while(r.next())a.add(new GuildLog(r.getString(1),r.getString(2),r.getString(3),r.getInt(4)));}}return a;});
	}
	public boolean storeGuildItem(long guild,UUID actor,String actorName,int cap,String item,String label,int count,String snbt){
		return db.inTransaction(c->{if(role(c,guild,actor)==null)return false;BitSet used=new BitSet(cap);try(var q=c.prepareStatement("SELECT slot FROM luna_guild_items WHERE guild_id=?")){q.setLong(1,guild);try(var r=q.executeQuery()){while(r.next())used.set(r.getInt(1));}}
			int slot=used.nextClearBit(0);if(slot>=cap)return false;
			try(var q=c.prepareStatement("INSERT INTO luna_guild_items(guild_id,slot,item_id,item_name,item_count,snbt) VALUES(?,?,?,?,?,?)")){q.setLong(1,guild);q.setInt(2,slot);q.setString(3,item);q.setString(4,label);q.setInt(5,count);q.setString(6,snbt);q.executeUpdate();}
			log(c,guild,actorName,"입고",label,count);return true;});
	}
	private int weight(String role){return switch(role==null?"":role){case "LEADER"->3;case "KNIGHT"->2;case "MEMBER"->1;default->0;};}
	public boolean withdrawGuildItem(long guild,int slot,UUID actor,String name){
		return db.inTransaction(c->{if(weight(role(c,guild,actor))<weight(options(c,guild).withdrawRole()))return false;
			GuildItem it=null;try(var q=c.prepareStatement("SELECT item_id,item_name,item_count,snbt FROM luna_guild_items WHERE guild_id=? AND slot=?")){q.setLong(1,guild);q.setInt(2,slot);try(var r=q.executeQuery()){if(r.next())it=new GuildItem(slot,r.getString(1),r.getString(2),r.getInt(3),r.getString(4));}}
			if(it==null)return false;try(var q=c.prepareStatement("DELETE FROM luna_guild_items WHERE guild_id=? AND slot=?")){q.setLong(1,guild);q.setInt(2,slot);if(q.executeUpdate()!=1)return false;}
			auction.insertMailInternal(c,actor,it.id(),it.name(),it.count(),it.snbt(),"길드 창고 출고");log(c,guild,name,"출고",it.name(),it.count());return true;
		});
	}
}
