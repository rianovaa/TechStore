package app;
import com.fasterxml.jackson.databind.*;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import javafx.application.*;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.scene.*;
import javafx.scene.control.*;
import javafx.scene.layout.*;

public class Main extends Application {
  final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
  final ObjectMapper om = new ObjectMapper();
  String base, auth; boolean admin;
  final BorderPane root = new BorderPane();
  final Map<String,Integer> cart = new LinkedHashMap<>();
  String trx = newTrx();
  static String newTrx() { return "TRX-" + UUID.randomUUID().toString().substring(0, 13).toUpperCase(); }

  interface Ok { void run(JsonNode n); }
  void call(String path, Object body, Ok ok) {
    try {
      var r = HttpRequest.newBuilder(URI.create(base + "/api" + path)).timeout(Duration.ofSeconds(20))
        .header("Authorization", auth).header("Content-Type", "application/json");
      if (body != null) r.POST(HttpRequest.BodyPublishers.ofString(om.writeValueAsString(body)));
      root.setCursor(Cursor.WAIT);
      http.sendAsync(r.build(), HttpResponse.BodyHandlers.ofString()).whenComplete((s, e) -> Platform.runLater(() -> {
        root.setCursor(Cursor.DEFAULT);
        try {
          if (e != null) msg("Server tidak dapat dihubungi. Coba lagi.");
          else if (s.statusCode() == 401) msg("Username/password salah");
          else if (s.statusCode() >= 300) msg(om.readTree(s.body()).path("message").asText("Ditolak (" + s.statusCode() + ")"));
          else ok.run(om.readTree(s.body().isEmpty() ? "null" : s.body()));
        } catch (Exception x) { msg(x.getMessage()); }
      }));
    } catch (Exception x) { msg(x.getMessage()); }
  }
  void msg(String m) { new Alert(Alert.AlertType.INFORMATION, m).show(); }
  static Button btn(String t, Runnable r) { var b = new Button(t); b.setOnAction(e -> r.run()); return b; }
  static TextField field(String p) { var f = new TextField(); f.setPromptText(p); return f; }
  static TableView<JsonNode> table(JsonNode data, String... cols) {
    var t = new TableView<JsonNode>();
    for (String c : cols) {
      var col = new TableColumn<JsonNode,String>(c.toUpperCase());
      col.setCellValueFactory(v -> new SimpleStringProperty(v.getValue().path(c).asText()));
      t.getColumns().add(col);
    }
    data.forEach(t.getItems()::add);
    t.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY);
    t.setPlaceholder(new Label("Belum ada data"));
    VBox.setVgrow(t, Priority.ALWAYS);
    return t;
  }
  void page(String title, Node... nodes) {
    var h = new Label(title); h.getStyleClass().add("title");
    var v = new VBox(14, h); v.getChildren().addAll(nodes); v.setPadding(new Insets(24));
    root.setCenter(v);
  }

  @Override public void start(javafx.stage.Stage stage) {
    var scene = new Scene(root, 1100, 700);
    scene.getStylesheets().add(getClass().getResource("/style.css").toExternalForm());
    stage.setScene(scene); stage.setTitle("TechStore"); login(); stage.show();
  }
  void login() {
    var url = field("https://alamat-server"); var user = field("Username");
    if (base != null) url.setText(base);
    var pass = new PasswordField(); pass.setPromptText("Password");
    var brand = new Label("TECHSTORE"); brand.getStyleClass().add("title");
    var masuk = btn("Masuk", () -> {
      base = url.getText().trim().replaceAll("/$", "");
      if (!base.startsWith("https://") && !base.startsWith("http://localhost")) { msg("Alamat server wajib HTTPS"); return; }
      auth = "Basic " + Base64.getEncoder().encodeToString((user.getText() + ":" + pass.getText()).getBytes(StandardCharsets.UTF_8));
      call("/me", null, n -> { admin = n.path("role").asText().equals("ROLE_ADMIN"); shell(); });
    });
    masuk.setDefaultButton(true);
    var form = new VBox(12, brand, url, user, pass, masuk);
    form.setMaxSize(340, VBox.USE_PREF_SIZE);
    root.setLeft(null); root.setCenter(form);
  }
  void shell() {
    var side = new VBox(8); side.getStyleClass().add("side");
    if (admin) side.getChildren().add(btn("Dashboard", this::dashboard));
    side.getChildren().addAll(btn("Penjualan", this::jual), btn("Riwayat", this::riwayat), btn("Produk & Stok", this::produk));
    if (admin) side.getChildren().add(btn("Pengguna", this::pengguna));
    side.getChildren().addAll(btn("Light / Dark", () -> {
      if (!root.getStyleClass().remove("dark")) root.getStyleClass().add("dark");
    }), btn("Keluar", () -> { auth = null; cart.clear(); trx = newTrx(); login(); }));
    root.setLeft(side);
    if (admin) dashboard(); else jual();
  }
  void dashboard() {
    call("/ringkasan", null, r -> call("/penjualan", null, s -> {
      var cards = new HBox(14);
      r.fieldNames().forEachRemaining(k -> { var l = new Label(k.toUpperCase() + "\n" + r.path(k).asText()); l.getStyleClass().add("card"); cards.getChildren().add(l); });
      page("Dashboard", cards, new Label("Riwayat transaksi"), table(s, "kode", "tanggal", "pelanggan", "total", "status"));
    }));
  }
  void produk() {
    call("/produk", null, d -> {
      var t = table(d, "kode", "nama", "kategori", "merek", "harga", "stok");
      if (!admin) { page("Produk & Stok", t); return; }
      var names = new String[]{"kode", "nama", "kategori", "merek", "harga", "stok"};
      var f = Arrays.stream(names).map(Main::field).toList();
      t.getSelectionModel().selectedItemProperty().addListener((o, a, n) -> {
        if (n != null) for (int i = 0; i < 6; i++) f.get(i).setText(n.path(names[i]).asText());
      });
      var bar = new HBox(8); bar.getChildren().addAll(f);
      bar.getChildren().add(btn("Simpan", () -> {
        var m = new HashMap<String,String>();
        for (int i = 0; i < 6; i++) m.put(names[i], f.get(i).getText().trim());
        call("/produk", m, n -> produk());
      }));
      page("Produk & Stok", t, bar);
    });
  }
  void jual() {
    call("/produk", null, d -> {
      var t = table(d, "kode", "nama", "harga", "stok");
      var qty = new Spinner<Integer>(1, 999, 1);
      var list = new ListView<String>(); var total = new Label(); total.getStyleClass().add("title");
      Runnable draw = () -> {
        list.getItems().clear(); long sum = 0;
        for (var p : d) {
          Integer n = cart.get(p.path("kode").asText()); if (n == null) continue;
          long sub = n * p.path("harga").asLong(); sum += sub;
          list.getItems().add(p.path("kode").asText() + " | " + p.path("nama").asText() + " x" + n + " = Rp" + String.format("%,d", sub));
        }
        total.setText("Total Rp" + String.format("%,d", sum));
      };
      var add = btn("Tambah ke keranjang", () -> {
        var p = t.getSelectionModel().getSelectedItem(); if (p == null) return;
        var k = p.path("kode").asText(); int n = cart.getOrDefault(k, 0) + qty.getValue();
        if (n > p.path("stok").asInt()) { msg("Stok tidak cukup"); return; }
        cart.put(k, n); draw.run();
      });
      var del = btn("Hapus item", () -> { var s = list.getSelectionModel().getSelectedItem(); if (s != null) { cart.remove(s.split(" \\| ")[0]); draw.run(); } });
      var nama = field("Nama pelanggan");
      var metode = new ComboBox<>(FXCollections.observableArrayList("Tunai", "Transfer Bank", "QRIS", "Kartu Debit")); metode.setValue("Tunai");
      var save = btn("Simpan transaksi", () -> {
        if (cart.isEmpty() || nama.getText().isBlank()) { msg("Isi keranjang dan nama pelanggan"); return; }
        var items = cart.entrySet().stream().map(x -> Map.of("kode", x.getKey(), "jumlah", x.getValue())).toList();
        call("/penjualan", Map.of("kode", trx, "pelanggan", nama.getText().trim(), "metode", metode.getValue(), "items", items),
          n -> { msg("Tersimpan: " + trx); cart.clear(); trx = newTrx(); jual(); });
      });
      var baru = btn("Kosongkan", () -> { cart.clear(); trx = newTrx(); draw.run(); });
      draw.run();
      page("Penjualan", t, new HBox(8, qty, add, del, baru), list, total, new HBox(8, nama, metode, save));
    });
  }
  void riwayat() {
    call("/penjualan", null, d -> {
      var all = table(d, "kode", "tanggal", "pelanggan", "metode", "total", "status");
      var cari = field("Cari kode, pelanggan, atau tanggal");
      var src = new ArrayList<>(all.getItems());
      cari.textProperty().addListener((o, a, n) -> all.getItems().setAll(src.stream().filter(x -> x.toString().toLowerCase().contains(n.toLowerCase())).toList()));
      var bar = new HBox(8, btn("Detail", () -> {
        var s = all.getSelectionModel().getSelectedItem();
        if (s != null) call("/penjualan/" + s.path("kode").asText(), null, x -> page("Detail " + s.path("kode").asText(), table(x, "nama", "merek", "jumlah", "harga", "subtotal"), btn("Kembali", this::riwayat)));
      }));
      if (admin) bar.getChildren().add(btn("VOID", () -> {
        var s = all.getSelectionModel().getSelectedItem(); if (s == null) return;
        var dlg = new TextInputDialog(); dlg.setHeaderText("VOID " + s.path("kode").asText() + "? Tulis alasan:");
        dlg.showAndWait().ifPresent(a -> call("/penjualan/" + s.path("kode").asText() + "/void", Map.of("alasan", a), n -> riwayat()));
      }));
      page("Riwayat Transaksi", cari, all, bar);
    });
  }
  void pengguna() {
    var u = field("Username"); var p = new PasswordField(); p.setPromptText("Password (min. 10)");
    var r = new ComboBox<>(FXCollections.observableArrayList("KASIR", "ADMIN")); r.setValue("KASIR");
    page("Tambah Pengguna", u, p, r, btn("Simpan", () -> call("/pengguna", Map.of("username", u.getText().trim(), "password", p.getText(), "role", r.getValue()), n -> { msg("Pengguna dibuat"); u.clear(); p.clear(); })));
  }
}
