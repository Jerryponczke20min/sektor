package pl.bosy.sektory;

import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.boss.*;
import org.bukkit.command.*;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.player.*;
import org.bukkit.event.vehicle.VehicleMoveEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.*;

public class Main extends JavaPlugin implements Listener {
    private static final int SEKTORY = 5;
    private static final int STREFA = 15;
    private static final int PASEK_OD = 50; // od ilu kratek widać pasek
    private final Map<UUID, BossBar> paski = new HashMap<>();
    private final Map<UUID, Long> komunikaty = new HashMap<>();

    @Override
    public void onEnable() {
        saveDefaultConfig();
        getServer().getPluginManager().registerEvents(this, this);
        // po załadowaniu wszystkich światów
        getServer().getScheduler().runTask(this, this::ustawGranice);
        getServer().getScheduler().runTaskTimer(this, this::odswiezPaski, 20L, 5L);
    }

    @Override
    public void onDisable() {
        paski.values().forEach(BossBar::removeAll);
        paski.clear();
    }

    private World swiat(String klucz) {
        return Bukkit.getWorld(getConfig().getString("swiaty." + klucz, ""));
    }

    private double cx() { return getConfig().getDouble("srodek.x"); }
    private double cz() { return getConfig().getDouble("srodek.z"); }
    private double polowa(String klucz) { return getConfig().getDouble("rozmiar." + klucz) / 2; }

    private void ustawGranice() {
        granica(swiat("glowny"), polowa("swiat") * 2);
        granica(swiat("nether"), polowa("nether") * 2);
        granica(swiat("end"), polowa("end") * 2);
    }

    private void granica(World w, double rozmiar) {
        if (w == null) return;
        WorldBorder b = w.getWorldBorder();
        if (w.equals(swiat("end"))) b.setCenter(0, 0);
        else if (w.equals(swiat("nether"))) b.setCenter(0, 0);
        else b.setCenter(cx(), cz());
        b.setSize(rozmiar);
    }

    // ---------- sektory ----------
    private static double lerp(double a, double b, double t) { return a + (b - a) * t; }

    /** Linia i (0 = krawędź spawnu): {środek x, środek z, połowa szerokości x, połowa długości z} */
    private double[] linia(int i) {
        double t = (double) i / SEKTORY;
        return new double[]{
                lerp(getConfig().getDouble("spawn.x"), cx(), t),
                lerp(getConfig().getDouble("spawn.z"), cz(), t),
                lerp(polowa("spawn"), polowa("swiat"), t),
                lerp(polowa("spawn_z"), polowa("swiat"), t)};
    }

    /** ujemne = w środku linii, dodatnie = na zewnątrz */
    private double odLinii(Location l, int i) {
        double[] k = linia(i);
        return Math.max(Math.abs(l.getX() - k[0]) - k[2], Math.abs(l.getZ() - k[1]) - k[3]);
    }

    private int sektor(Location l) {
        int s = 0;
        while (s < SEKTORY && odLinii(l, s) > 0) s++;
        return s;
    }

    private boolean przyGranicy(Location l) {
        if (!l.getWorld().equals(swiat("glowny"))) return false;
        for (int i = 0; i < SEKTORY; i++)
            if (Math.abs(odLinii(l, i)) <= STREFA) return true;
        return false;
    }

    private boolean chronione(Location l) {
        return naSpawnie(l) || przyGranicy(l);
    }

    // ---------- pasek u góry ----------
    private void odswiezPaski() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            Location l = p.getLocation();
            int linia = -1;
            double min = PASEK_OD;
            if (l.getWorld().equals(swiat("glowny"))) {
                for (int i = 0; i < SEKTORY; i++) {
                    double d = Math.abs(odLinii(l, i));
                    if (d <= min) { min = d; linia = i; }
                }
            }
            BossBar pasek = paski.get(p.getUniqueId());
            if (linia < 0) {
                if (pasek != null) pasek.setVisible(false);
                continue;
            }
            if (pasek == null) {
                pasek = Bukkit.createBossBar("", BarColor.PURPLE, BarStyle.SOLID);
                pasek.addPlayer(p);
                paski.put(p.getUniqueId(), pasek);
            }
            int cel = sektor(l) <= linia ? linia + 1 : linia;
            pasek.setTitle("§d" + nazwa(cel) + " §fza " + (int) Math.ceil(min) + " kratek");
            pasek.setProgress(Math.max(0, Math.min(1, min / PASEK_OD)));
            pasek.setVisible(true);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        BossBar pasek = paski.remove(e.getPlayer().getUniqueId());
        if (pasek != null) pasek.removeAll();
    }

    private String nazwa(int s) { return s == 0 ? "Spawn" : "Sektor " + s; }

    private void przekroczenie(Player p, Location z, Location na) {
        if (!na.getWorld().equals(swiat("glowny")) || !z.getWorld().equals(na.getWorld())) return;
        int a = sektor(z), b = sektor(na);
        if (a == b) return;

        boolean naZewnatrz = b > a;
        double[] k = linia(naZewnatrz ? a : a - 1);
        double przesun = naZewnatrz ? STREFA + 2 : -(STREFA + 2);
        double celX = k[2] + przesun, celZ = k[3] + przesun;
        double dx = na.getX() - k[0], dz = na.getZ() - k[1];

        if (naZewnatrz) {
            if (Math.abs(dx) - k[2] >= Math.abs(dz) - k[3]) dx = Math.copySign(celX, dx);
            else dz = Math.copySign(celZ, dz);
        } else {
            dx = Math.max(-celX, Math.min(celX, dx));
            dz = Math.max(-celZ, Math.min(celZ, dz));
        }

        int x = (int) Math.floor(k[0] + dx), zz = (int) Math.floor(k[1] + dz);
        Block gora = na.getWorld().getHighestBlockAt(x, zz, HeightMap.MOTION_BLOCKING);
        Location dokad = new Location(na.getWorld(), x + 0.5, gora.getY() + 1, zz + 0.5, na.getYaw(), na.getPitch());
        if (gora.getType() == Material.LAVA) {
            // nie tepamy w lawę, cofamy gracza
            dokad = z.clone();
            wiadomosc(p, "§cPo drugiej stronie jest lawa, przejdź w innym miejscu.");
        }

        Location finalny = dokad;
        getServer().getScheduler().runTask(this, () -> {
            if (!p.isOnline() || sektor(p.getLocation()) == sektor(finalny)) return;
            p.leaveVehicle();
            p.setFallDistance(0);
            p.teleport(finalny);
            p.sendTitle("§d" + nazwa(sektor(finalny)), "", 5, 30, 10);
        });
    }

    @EventHandler(ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        if (e instanceof PlayerTeleportEvent || !e.hasChangedBlock()) return;
        przekroczenie(e.getPlayer(), e.getFrom(), e.getTo());
    }

    @EventHandler
    public void onVehicle(VehicleMoveEvent e) {
        for (Entity pas : e.getVehicle().getPassengers())
            if (pas instanceof Player p) przekroczenie(p, e.getFrom(), e.getTo());
    }

    // ---------- zakaz niszczenia i budowania przy granicy ----------
    private boolean zablokuj(Player p, Location l) {
        if (p.hasPermission("bosysektory.admin") || !chronione(l)) return false;
        wiadomosc(p, naSpawnie(l) ? "§cNa spawnie nie można niszczyć ani budować." : "§cNie możesz tego robić przy granicy sektora.");
        return true;
    }

    @EventHandler(ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        if (zablokuj(e.getPlayer(), e.getBlock().getLocation())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        if (zablokuj(e.getPlayer(), e.getBlock().getLocation())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBucket(PlayerBucketEmptyEvent e) {
        if (zablokuj(e.getPlayer(), e.getBlock().getLocation())) e.setCancelled(true);
    }

    @EventHandler
    public void onEntityExplode(EntityExplodeEvent e) {
        e.blockList().removeIf(b -> chronione(b.getLocation()));
    }

    @EventHandler
    public void onBlockExplode(BlockExplodeEvent e) {
        e.blockList().removeIf(b -> chronione(b.getLocation()));
    }

    // ---------- portale ----------
    private boolean naSpawnie(Location l) {
        return l.getWorld().equals(swiat("glowny")) && sektor(l) == 0;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPortal(PlayerPortalEvent e) {
        Player p = e.getPlayer();
        // portal powrotny w endzie
        if (e.getFrom().getWorld().equals(swiat("end"))
                && e.getCause() == PlayerTeleportEvent.TeleportCause.END_PORTAL) {
            Location powrot = getConfig().getLocation("cel.powrot");
            if (powrot == null || powrot.getWorld() == null) return;
            e.setCancelled(true);
            getServer().getScheduler().runTask(this, () -> p.teleport(powrot));
            return;
        }
        // portal na spawnie netheru (do 20 kratek od celu z /portal nether)
        if (e.getFrom().getWorld().equals(swiat("nether"))
                && e.getCause() == PlayerTeleportEvent.TeleportCause.NETHER_PORTAL) {
            Location spawnNether = getConfig().getLocation("cel.nether");
            Location powrot = getConfig().getLocation("cel.powrotnether");
            if (spawnNether == null || powrot == null || powrot.getWorld() == null) return;
            if (!e.getFrom().getWorld().equals(spawnNether.getWorld())
                    || e.getFrom().distance(spawnNether) > 20) return; // inne portale normalnie
            e.setCancelled(true);
            getServer().getScheduler().runTask(this, () -> p.teleport(powrot));
            return;
        }
        if (!e.getFrom().getWorld().equals(swiat("glowny"))) return;

        String typ;
        if (e.getCause() == PlayerTeleportEvent.TeleportCause.END_PORTAL) typ = "end";
        else if (e.getCause() == PlayerTeleportEvent.TeleportCause.NETHER_PORTAL) typ = "nether";
        else return;

        if (!naSpawnie(e.getFrom())) {
            if (typ.equals("end")) {
                e.setCancelled(true);
                wiadomosc(p, "§cDo endu wejdziesz tylko przez portal na spawnie.");
            }
            return;
        }

        Location cel = getConfig().getLocation("cel." + typ);
        if (cel == null || cel.getWorld() == null) {
            e.setCancelled(true);
            wiadomosc(p, "§cCel portalu nie jest ustawiony (/portal " + typ + ").");
            return;
        }
        e.setCancelled(true);
        getServer().getScheduler().runTask(this, () -> p.teleport(cel));
    }

    // pierwsze wyjście z endu (napisy końcowe) idzie przez respawn, nie przez portal
    @EventHandler(priority = EventPriority.HIGH)
    public void onRespawn(PlayerRespawnEvent e) {
        if (e.getRespawnReason() != PlayerRespawnEvent.RespawnReason.END_PORTAL) return;
        Location powrot = getConfig().getLocation("cel.powrot");
        if (powrot != null && powrot.getWorld() != null) e.setRespawnLocation(powrot);
    }

    @EventHandler(ignoreCancelled = true)
    public void onEntityPortal(EntityPortalEvent e) {
        // przedmioty i moby nie przejdą przez portal endu poza spawnem
        if (e.getFrom().getWorld().equals(swiat("glowny")) && !naSpawnie(e.getFrom())
                && e.getTo() != null && e.getTo().getWorld().equals(swiat("end")))
            e.setCancelled(true);
    }

    private void wiadomosc(Player p, String tekst) {
        long teraz = System.currentTimeMillis();
        if (teraz - komunikaty.getOrDefault(p.getUniqueId(), 0L) < 2000) return;
        komunikaty.put(p.getUniqueId(), teraz);
        p.sendMessage(tekst);
    }

    private boolean pasuje(int swiat, int spawnX, int spawnZ, double x, double z, String co, int rozmiar) {
        if (rozmiar < 32) return false;
        if (!co.equals("swiat") && !co.equals("spawn")) return true;
        double luzX = (swiat - spawnX) / 2.0 - Math.abs(x - cx());
        double luzZ = (swiat - spawnZ) / 2.0 - Math.abs(z - cz());
        return spawnX >= 40 && spawnZ >= 40 && Math.min(luzX, luzZ) >= 40 * SEKTORY;
    }

    // ---------- komendy ----------
    @Override
    public boolean onCommand(CommandSender s, Command c, String label, String[] args) {
        if (c.getName().equals("granica")) {
            if (args.length != 2 || !List.of("swiat", "spawn", "nether", "end").contains(args[0])) return false;
            int rozmiar;
            try { rozmiar = Integer.parseInt(args[1]); }
            catch (NumberFormatException ex) { return false; }

            boolean sw = args[0].equals("swiat"), sp = args[0].equals("spawn");
            if (!pasuje(sw ? rozmiar : getConfig().getInt("rozmiar.swiat"),
                    sp ? rozmiar : getConfig().getInt("rozmiar.spawn"),
                    sp ? rozmiar : getConfig().getInt("rozmiar.spawn_z"),
                    getConfig().getDouble("spawn.x"), getConfig().getDouble("spawn.z"), args[0], rozmiar)) {
                s.sendMessage("§cZły rozmiar: spawn min. 40, a od spawnu do granicy świata min. 200 kratek z każdej strony.");
                return true;
            }
            if (sp) getConfig().set("rozmiar.spawn_z", rozmiar);
            getConfig().set("rozmiar." + args[0], rozmiar);
            saveConfig();
            ustawGranice();
            s.sendMessage("§aUstawiono " + args[0] + ": " + rozmiar + "x" + rozmiar);
            return true;
        }
        if (!(s instanceof Player p)) return true;
        if (c.getName().equals("portal")) {
            if (args.length != 1 || !List.of("end", "nether", "powrot", "powrotnether").contains(args[0])) return false;
            getConfig().set("cel." + args[0], p.getLocation());
            saveConfig();
            p.sendMessage("§aUstawiono cel portalu: " + args[0]);
            return true;
        }
        if ((args.length == 2 || args.length == 3) && args[0].equals("spawn")) {
            if (!p.hasPermission("bosysektory.admin")) { p.sendMessage("§cBrak uprawnień."); return true; }
            if (!p.getWorld().equals(swiat("glowny"))) { p.sendMessage("§cSpawn ustawisz tylko w głównym świecie."); return true; }
            int szer, dl;
            try {
                szer = Integer.parseInt(args[1]);
                dl = args.length == 3 ? Integer.parseInt(args[2]) : szer;
            } catch (NumberFormatException ex) { return false; }
            double x = p.getLocation().getBlockX(), z = p.getLocation().getBlockZ();
            if (!pasuje(getConfig().getInt("rozmiar.swiat"), szer, dl, x, z, "spawn", Math.min(szer, dl))) {
                p.sendMessage("§cZły rozmiar lub miejsce: spawn min. 40 i min. 200 kratek od granicy świata.");
                return true;
            }
            getConfig().set("spawn.x", x);
            getConfig().set("spawn.z", z);
            getConfig().set("rozmiar.spawn", szer);
            getConfig().set("rozmiar.spawn_z", dl);
            saveConfig();
            p.sendMessage("§aSektor spawn: " + szer + "x" + dl + " (X x Z) ze środkiem tutaj.");
            return true;
        }
        if (!p.getWorld().equals(swiat("glowny"))) p.sendMessage("§7W tym świecie nie ma sektorów.");
        else p.sendMessage("§dJesteś w: " + nazwa(sektor(p.getLocation())));
        return true;
    }
}
