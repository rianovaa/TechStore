package app;
import java.util.*;
import java.math.BigDecimal;
import org.springframework.boot.*;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.userdetails.*;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@SpringBootApplication
@RestController
@RequestMapping("/api")
public class Server {
  private final JdbcTemplate db;
  public Server(JdbcTemplate db) { this.db = db; }
  public static void main(String[] a) { SpringApplication.run(Server.class, a); }
  public record Produk(String kode, String nama, String kategori, String merek, BigDecimal harga, Integer stok) {}
  public record Item(String kode, int jumlah) {}
  public record Jual(String kode, String pelanggan, String metode, List<Item> items) {}
  public record Akun(String username, String password, String role) {}
  public record Alasan(String alasan) {}

  @Bean BCryptPasswordEncoder encoder() { return new BCryptPasswordEncoder(); }
  @Bean SecurityFilterChain chain(HttpSecurity h) throws Exception {
    return h.csrf(c -> c.disable()).httpBasic(Customizer.withDefaults())
      .authorizeHttpRequests(r -> r
        .requestMatchers("/error").permitAll()
        .requestMatchers(HttpMethod.GET, "/api/me", "/api/produk", "/api/penjualan", "/api/penjualan/*").authenticated()
        .requestMatchers(HttpMethod.POST, "/api/penjualan").authenticated()
        .anyRequest().hasRole("ADMIN")).build();
  }
  @Bean UserDetailsService users() {
    return n -> db.query("select * from tabel_pengguna where username=? and aktif", (r, i) ->
        User.withUsername(n).password(r.getString("password_hash")).roles(r.getString("role")).build(), n)
      .stream().findFirst().orElseThrow(() -> new UsernameNotFoundException(n));
  }
  @Bean CommandLineRunner admin() {
    return a -> {
      String p = System.getenv("ADMIN_PASSWORD");
      if (p != null && p.length() >= 10 && db.queryForObject("select count(*) from tabel_pengguna", Integer.class) == 0)
        db.update("insert into tabel_pengguna values ('admin',?,'ADMIN',true)", encoder().encode(p));
    };
  }
  private static void wajib(boolean ok, String m) { if (!ok) throw new ResponseStatusException(HttpStatus.CONFLICT, m); }
  private static boolean isi(String s) { return s != null && !s.isBlank(); }

  @GetMapping("/me") Map<String,String> me(Authentication a) {
    return Map.of("role", a.getAuthorities().iterator().next().getAuthority());
  }
  @GetMapping("/produk") List<Map<String,Object>> produk() {
    return db.queryForList("select kode_produk kode,nama_produk nama,kategori_produk kategori,merek_produk merek,harga_produk harga,stok_produk stok from tabel_produk order by 1");
  }
  @PostMapping("/produk") void simpan(@RequestBody Produk p) {
    wajib(isi(p.kode()) && isi(p.nama()) && isi(p.kategori()) && isi(p.merek()), "Semua field wajib diisi");
    wajib(p.harga() != null && p.harga().signum() > 0 && p.stok() != null && p.stok() >= 0, "Harga/stok tidak valid");
    db.update("insert into tabel_produk values (?,?,?,?,?,?) on conflict (kode_produk) do update set nama_produk=excluded.nama_produk, kategori_produk=excluded.kategori_produk, merek_produk=excluded.merek_produk, harga_produk=excluded.harga_produk, stok_produk=excluded.stok_produk",
      p.kode(), p.nama(), p.kategori(), p.merek(), p.harga(), p.stok());
  }
  @PostMapping("/penjualan") @Transactional public void jual(@RequestBody Jual j) {
    wajib(isi(j.kode()) && isi(j.pelanggan()) && isi(j.metode()) && j.items() != null && !j.items().isEmpty(), "Data belum lengkap");
    // kode dari klien = kunci idempotensi
    if (db.update("insert into tabel_penjualan values (?,(now() at time zone 'Asia/Jakarta')::date,?,?,0) on conflict do nothing", j.kode(), j.pelanggan(), j.metode()) == 0) {
      Map<String,Integer> lama = new HashMap<>(), baru = new HashMap<>();
      db.query("select kode_produk,jumlah_pembelian from tabel_detail_penjualan where kode_penjualan=?",
        r -> { lama.merge(r.getString(1), r.getInt(2), Integer::sum); }, j.kode());
      j.items().forEach(i -> baru.merge(i.kode(), i.jumlah(), Integer::sum));
      wajib(lama.equals(baru), "Transaksi ini sudah tersimpan dengan isi berbeda. Cek Riwayat.");
      return;
    }
    for (Item it : j.items().stream().sorted(Comparator.comparing(Item::kode)).toList()) {
      wajib(it.jumlah() > 0, "Jumlah harus positif");
      var rows = db.queryForList("update tabel_produk set stok_produk=stok_produk-? where kode_produk=? and stok_produk>=? returning *", it.jumlah(), it.kode(), it.jumlah());
      wajib(!rows.isEmpty(), "Stok tidak cukup: " + it.kode());
      var p = rows.get(0);
      var harga = (BigDecimal) p.get("harga_produk");
      Long id = db.queryForObject("insert into tabel_detail_penjualan(jumlah_pembelian,harga_satuan,subtotal,kode_penjualan,kode_produk) values (?,?,?,?,?) returning id_detail",
        Long.class, it.jumlah(), harga, harga.multiply(BigDecimal.valueOf(it.jumlah())), j.kode(), it.kode());
      db.update("insert into tabel_snapshot_produk values (?,?,?,?)", id, p.get("nama_produk"), p.get("kategori_produk"), p.get("merek_produk"));
    }
    db.update("update tabel_penjualan set total_harga=(select sum(subtotal) from tabel_detail_penjualan where kode_penjualan=?) where kode_penjualan=?", j.kode(), j.kode());
  }
  @GetMapping("/penjualan") List<Map<String,Object>> riwayat() {
    return db.queryForList("select p.kode_penjualan kode,p.tanggal_penjualan::text tanggal,nama_pelanggan pelanggan,metode_pembayaran metode,total_harga total,case when b.kode_penjualan is null then 'AKTIF' else 'VOID' end status from tabel_penjualan p left join tabel_pembatalan b using(kode_penjualan) order by 2 desc,1 desc");
  }
  @GetMapping("/penjualan/{kode}") List<Map<String,Object>> detail(@PathVariable String kode) {
    return db.queryForList("select s.nama_produk nama,s.merek_produk merek,jumlah_pembelian jumlah,harga_satuan harga,subtotal from tabel_detail_penjualan d join tabel_snapshot_produk s using(id_detail) where kode_penjualan=? order by id_detail", kode);
  }
  @PostMapping("/penjualan/{kode}/void") @Transactional public void batal(@PathVariable String kode, @RequestBody Alasan a, Authentication u) {
    wajib(db.update("insert into tabel_pembatalan(kode_penjualan,username,alasan) values (?,?,?) on conflict do nothing", kode, u.getName(), a.alasan()) == 1, "Transaksi sudah VOID");
    db.update("update tabel_produk p set stok_produk=stok_produk+d.n from (select kode_produk,sum(jumlah_pembelian) n from tabel_detail_penjualan where kode_penjualan=? group by 1) d where p.kode_produk=d.kode_produk", kode);
  }
  @GetMapping("/ringkasan") Map<String,Object> ringkasan() {
    return db.queryForMap("select (select count(*) from tabel_produk) produk,(select coalesce(sum(stok_produk),0) from tabel_produk) stok,count(*) transaksi,coalesce(sum(total_harga),0) pendapatan from tabel_penjualan where kode_penjualan not in (select kode_penjualan from tabel_pembatalan)");
  }
  @PostMapping("/pengguna") void pengguna(@RequestBody Akun u) {
    wajib(isi(u.username()) && u.password() != null && u.password().length() >= 10, "Password minimal 10 karakter");
    wajib(db.update("insert into tabel_pengguna values (?,?,?,true) on conflict do nothing", u.username(), encoder().encode(u.password()), u.role()) == 1, "Username sudah ada");
  }
}
