import java.sql.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.*;
import java.util.*;

public class ReservationService {
    private static final Object LOCK = new Object();
    private static final Object LOG_LOCK = new Object();
    private static final Map<String, Integer> SESSIONS = new HashMap<>();
    private static final Map<String, String> ROLES = new HashMap<>();
    private static final Map<String, String> NAMES = new HashMap<>();
    private static final String[] RES_HEADERS = {"ID", "Utilisateur", "Salle", "Date", "Debut", "Fin", "Motif", "Statut"};
    private static final String[] ROOM_HEADERS = {"ID", "Nom", "Type", "Capacite", "Disponible"};
    private static final String[] STATUSES = {"ACTIVE", "ANNULEE"};
    public static void register(String token, Response response) {
        synchronized (SESSIONS) {
            SESSIONS.put(token, response.userId);
            ROLES.put(token, response.role);
            NAMES.put(token, response.userName);
        }
    }
    public static void unregister(String token) {
        synchronized (SESSIONS) {
            SESSIONS.remove(token);
            ROLES.remove(token);
            NAMES.remove(token);
        }
    }
    private static boolean authenticated(String token) {
        synchronized (SESSIONS) { return SESSIONS.containsKey(token); }
    }
    private static int sessionId(String token) {
        synchronized (SESSIONS) { return SESSIONS.getOrDefault(token, 0); }
    }
    private static boolean admin(String token) {
        synchronized (SESSIONS) { return "ADMIN".equals(ROLES.get(token)); }
    }
    private static String actor(String token) {
        synchronized (SESSIONS) { return NAMES.getOrDefault(token, "inconnu"); }
    }
    private static Response ok(String text) { return new Response(true, text); }
    private static Response fail(String text) { return new Response(false, text); }
    public static Response handle(Request request, String token) {
        Response response;
        try {
            if (request == null || request.action == null) return fail("Requete invalide.");
            if ("login".equals(request.action)) {
                response = login(request);
                if (response.success) register(token, response);
                log(request, token, response);
                return response;
            }
            if (!authenticated(token)) return fail("Authentification requise.");
            switch (request.action) {
                case "rooms": response = rooms(); break;
                case "reservations": response = reservations(request); break;
                case "stats": response = stats(); break;
                case "addReservation": response = saveReservation(request, token, false); break;
                case "editReservation": response = saveReservation(request, token, true); break;
                case "cancelReservation": response = cancelReservation(request, token); break;
                case "deleteReservation": response = deleteReservation(request, token); break;
                case "addRoom": response = saveRoom(request, token, false); break;
                case "editRoom": response = saveRoom(request, token, true); break;
                case "deleteRoom": response = deleteRoom(request, token); break;
                case "exportCsv": response = exportCsv(); break;
                case "saveBinary": response = saveBinary(); break;
                case "readBinary": response = readBinary(); break;
                default: response = fail("Operation inconnue.");
            }
        } catch (Exception ex) {
            response = fail("Erreur : " + ex.getMessage());
        }
        log(request, token, response);
        return response;
    }
    private static Response login(Request r) throws Exception {
        if (r.email == null || r.password == null) return fail("Email et mot de passe requis.");
        Properties credentials = new Properties();
        try (InputStream stream = Files.newInputStream(Paths.get("login.properties"))) {
            credentials.load(stream);
        }
        String email = r.email.trim();
        boolean valid = false;
        for (String prefix : credentials.stringPropertyNames()) {
            if (!prefix.endsWith(".email")) continue;
            String userKey = prefix.substring(0, prefix.length() - 6);
            if (email.equalsIgnoreCase(credentials.getProperty(prefix).trim())
                    && r.password.equals(credentials.getProperty(userKey + ".password", ""))) {
                valid = true;
                break;
            }
        }
        if (!valid) return fail("Email ou mot de passe incorrect.");
        try (Connection c = DatabaseConnection.open(); PreparedStatement p = c.prepareStatement("SELECT id,nom,role FROM Utilisateur WHERE LOWER(email)=LOWER(?)")) {
            p.setString(1, email);
            try (ResultSet rs = p.executeQuery()) {
                if (!rs.next()) return fail("Utilisateur non present dans la base du serveur.");
                Response answer = ok("Authentification reussie.");
                answer.userId = rs.getInt(1);
                answer.userName = rs.getString(2);
                answer.role = rs.getString(3);
                return answer;
            }
        }
    }
    private static Response rooms() throws Exception {
        Response response = ok("Salles chargees.");
        try (Connection c = DatabaseConnection.open(); Statement s = c.createStatement(); ResultSet rs = s.executeQuery("SELECT id,nom,type,capacite,disponible FROM Salle ORDER BY id")) {
            while (rs.next()) response.rows.add(new String[]{""+rs.getInt(1), rs.getString(2), rs.getString(3), ""+rs.getInt(4), rs.getBoolean(5) ? "Oui" : "Non"});
        }
        return response;
    }
    private static Response reservations(Request r) throws Exception {
        Response response = ok("Reservations chargees.");
        String sql = "SELECT r.id,u.nom,s.nom,r.date,r.heureDebut,r.heureFin,r.motif,r.statut FROM Reservation r JOIN Utilisateur u ON r.idUtilisateur=u.id JOIN Salle s ON r.idSalle=s.id WHERE (?='' OR LOWER(u.nom) LIKE ? OR LOWER(s.nom) LIKE ? OR LOWER(r.motif) LIKE ? OR CAST(r.id AS VARCHAR(20))=?) ORDER BY r.date DESC,r.heureDebut,r.id";
        String term = r.search == null ? "" : r.search.trim().toLowerCase(Locale.ROOT);
        try (Connection c = DatabaseConnection.open(); PreparedStatement p = c.prepareStatement(sql)) {
            p.setString(1, term);
            for (int k=2; k<=4; k++) p.setString(k, "%"+term+"%");
            p.setString(5, term);
            try (ResultSet rs = p.executeQuery()) {
                while (rs.next()) response.rows.add(new String[]{""+rs.getInt(1),rs.getString(2),rs.getString(3),rs.getString(4),rs.getString(5),rs.getString(6),rs.getString(7),rs.getString(8)});
            }
        }
        return response;
    }
    private static Response stats() throws Exception {
        Response response = ok("Statistiques.");
        try (Connection c = DatabaseConnection.open(); Statement s = c.createStatement()) {
            int rooms = count(s, "SELECT COUNT(*) FROM Salle");
            int available = count(s, "SELECT COUNT(*) FROM Salle WHERE disponible=TRUE");
            int reservations = count(s, "SELECT COUNT(*) FROM Reservation");
            int active = count(s, "SELECT COUNT(*) FROM Reservation WHERE statut='ACTIVE'");
            int cancelled = count(s, "SELECT COUNT(*) FROM Reservation WHERE statut='ANNULEE'");
            response.stats = new String[]{""+rooms,""+available,""+reservations,""+active,""+cancelled};
        }
        return response;
    }
    private static int count(Statement s, String sql) throws SQLException {
        try (ResultSet rs = s.executeQuery(sql)) { rs.next(); return rs.getInt(1); }
    }
    private static boolean validReservation(Request r) {
        try {
            LocalDate.parse(r.date);
            return LocalTime.parse(r.start).isBefore(LocalTime.parse(r.end)) && r.reason != null && !r.reason.trim().isEmpty();
        } catch (RuntimeException ex) { return false; }
    }
    private static Response saveReservation(Request r, String token, boolean edit) throws Exception {
        if (!validReservation(r)) return fail("Date AAAA-MM-JJ, heures HH:MM et motif valide requis.");
        synchronized (LOCK) {
            try (Connection c = DatabaseConnection.open()) {
                c.setAutoCommit(false);
                try {
                    int owner = sessionId(token);
                    if (edit) {
                        try (PreparedStatement p = c.prepareStatement("SELECT idUtilisateur FROM Reservation WHERE id=?")) {
                            p.setInt(1,r.id);
                            try (ResultSet rs=p.executeQuery()) {
                                if (!rs.next()) { c.rollback(); return fail("Reservation inexistante."); }
                                if (!admin(token) && rs.getInt(1)!=owner) { c.rollback(); return fail("Modification non autorisee."); }
                            }
                        }
                    }
                    try (PreparedStatement p=c.prepareStatement("SELECT disponible FROM Salle WHERE id=?")) {
                        p.setInt(1,r.roomId);
                        try (ResultSet rs=p.executeQuery()) {
                            if (!rs.next() || !rs.getBoolean(1)) { c.rollback(); return fail("Salle indisponible ou inexistante."); }
                        }
                    }
                    try (PreparedStatement p=c.prepareStatement("SELECT COUNT(*) FROM Reservation WHERE idSalle=? AND date=? AND statut='ACTIVE' AND heureDebut < ? AND heureFin > ? AND id<>?")) {
                        p.setInt(1,r.roomId);
                        p.setDate(2,java.sql.Date.valueOf(r.date));
                        p.setTime(3,java.sql.Time.valueOf(r.end+":00"));
                        p.setTime(4,java.sql.Time.valueOf(r.start+":00"));
                        p.setInt(5,edit?r.id:-1);
                        try (ResultSet rs=p.executeQuery()) {
                            rs.next();
                            if (rs.getInt(1)>0) { c.rollback(); return fail("Salle indisponible : ce creneau est deja reserve."); }
                        }
                    }
                    String sql=edit ? "UPDATE Reservation SET idSalle=?,date=?,heureDebut=?,heureFin=?,motif=?,statut='ACTIVE' WHERE id=?" : "INSERT INTO Reservation(idSalle,date,heureDebut,heureFin,motif,statut,idUtilisateur) VALUES(?,?,?,?,?,'ACTIVE',?)";
                    try (PreparedStatement p=c.prepareStatement(sql)) {
                        p.setInt(1,r.roomId);
                        p.setDate(2,java.sql.Date.valueOf(r.date));
                        p.setTime(3,java.sql.Time.valueOf(r.start+":00"));
                        p.setTime(4,java.sql.Time.valueOf(r.end+":00"));
                        p.setString(5,r.reason.trim());
                        p.setInt(6,edit?r.id:owner);
                        p.executeUpdate();
                    }
                    c.commit();
                    return ok(edit?"Reservation modifiee.":"Reservation ajoutee.");
                } catch (Exception ex) { c.rollback(); throw ex; }
            }
        }
    }
    private static Response cancelReservation(Request r, String token) throws Exception {
        return changeReservation(r,token,true);
    }
    private static Response deleteReservation(Request r, String token) throws Exception {
        return changeReservation(r,token,false);
    }
    private static Response changeReservation(Request r, String token, boolean cancel) throws Exception {
        synchronized (LOCK) {
            try (Connection c=DatabaseConnection.open(); PreparedStatement p=c.prepareStatement(cancel ? "UPDATE Reservation SET statut='ANNULEE' WHERE id=? AND (idUtilisateur=? OR ?=TRUE)" : "DELETE FROM Reservation WHERE id=? AND (idUtilisateur=? OR ?=TRUE)")) {
                p.setInt(1,r.id);
                p.setInt(2,sessionId(token));
                p.setBoolean(3,admin(token));
                return p.executeUpdate()>0 ? ok(cancel?"Reservation annulee.":"Reservation supprimee.") : fail("Reservation absente ou operation non autorisee.");
            }
        }
    }
    private static Response saveRoom(Request r,String token,boolean edit) throws Exception {
        if (!admin(token)) return fail("Acces reserve a l'administrateur.");
        if (r.name==null || r.name.trim().isEmpty() || r.description==null || r.description.trim().isEmpty() || r.capacity<=0) return fail("Nom, type et capacite valide requis.");
        synchronized (LOCK) {
            String sql=edit?"UPDATE Salle SET nom=?,type=?,capacite=?,disponible=? WHERE id=?":"INSERT INTO Salle(nom,type,capacite,disponible) VALUES(?,?,?,?)";
            try (Connection c=DatabaseConnection.open();PreparedStatement p=c.prepareStatement(sql)) {
                p.setString(1,r.name.trim());p.setString(2,r.description.trim());p.setInt(3,r.capacity);p.setBoolean(4,r.available);
                if(edit)p.setInt(5,r.id);
                return p.executeUpdate()>0?ok(edit?"Salle modifiee.":"Salle ajoutee."):fail("Salle introuvable.");
            }
        }
    }
    private static Response deleteRoom(Request r,String token) throws Exception {
        if (!admin(token)) return fail("Acces reserve a l'administrateur.");
        synchronized (LOCK) {
            try (Connection c=DatabaseConnection.open();PreparedStatement p=c.prepareStatement("DELETE FROM Salle WHERE id=?")) {
                p.setInt(1,r.id);
                return p.executeUpdate()>0?ok("Salle supprimee."):fail("Salle introuvable.");
            } catch (SQLException ex) { return fail("Salle associee a des reservations : suppression impossible."); }
        }
    }
    private static Response exportCsv() throws Exception {
        synchronized (LOCK) {
            Response data=reservations(new Request("reservations"));
            Files.createDirectories(Paths.get("exports"));
            Path path=Paths.get("exports","reservations.csv");
            try (BufferedWriter writer=Files.newBufferedWriter(path,StandardCharsets.UTF_8)) {
                writer.write('\ufeff');
                writeCsv(writer,RES_HEADERS);
                for (String[] row:data.rows) writeCsv(writer,row);
            }
            return ok("Export CSV cree : "+path.toAbsolutePath());
        }
    }
    private static void writeCsv(Writer writer,String[] row) throws IOException {
        for(int i=0;i<row.length;i++) {
            if(i>0)writer.write(';');
            writer.write('"');
            writer.write((row[i]==null?"":row[i]).replace("\"","\"\""));
            writer.write('"');
        }
        writer.write(System.lineSeparator());
    }
    private static Response saveBinary() throws Exception {
        synchronized (LOCK) {
            Response data=reservations(new Request("reservations"));
            Files.createDirectories(Paths.get("exports"));
            Path path=Paths.get("exports","reservations.bin");
            try (ObjectOutputStream out=new ObjectOutputStream(Files.newOutputStream(path))) {
                out.writeObject(data.rows);
            }
            return ok("Sauvegarde binaire creee : "+path.toAbsolutePath());
        }
    }
    private static Response readBinary() throws Exception {
        Path path=Paths.get("exports","reservations.bin");
        if (!Files.exists(path)) return fail("Aucune sauvegarde binaire disponible.");
        try (ObjectInputStream in=new ObjectInputStream(Files.newInputStream(path))) {
            Object object=in.readObject();
            if (!(object instanceof List)) return fail("Contenu binaire invalide.");
            Response result=ok("Sauvegarde binaire lue.");
            for(Object row:(List<?>)object) {
                if(!(row instanceof String[]) || ((String[])row).length != RES_HEADERS.length) return fail("Contenu binaire invalide.");
                result.rows.add((String[])row);
            }
            return result;
        }
    }
    private static void log(Request request,String token,Response response) {
        synchronized (LOG_LOCK) {
            try {
                String text=LocalDateTime.now()+" | "+(request.email==null?actor(token):request.email)+" | "+request.action+" | "+(response.success?"SUCCES":"ECHEC")+" | "+response.message+System.lineSeparator();
                Files.write(Paths.get("logs.txt"),text.getBytes(StandardCharsets.UTF_8),StandardOpenOption.CREATE,StandardOpenOption.APPEND);
            } catch(IOException ex) { System.err.println("Journal : "+ex.getMessage()); }
        }
    }
}
