import javax.swing.SwingUtilities;

public class ReservationApp {
    public static void main(String[] args) {
        String mode = args.length == 0 ? "app" : args[0].toLowerCase();
        if ("serveur".equals(mode) || "server".equals(mode)) {
            ReservationServer.main(new String[0]);
        } else if ("client".equals(mode)) {
            SwingUtilities.invokeLater(ReservationClient::new);
        } else if ("test".equals(mode)) {
            try {
                ReservationTests.main(new String[0]);
            } catch (Exception ex) {
                ex.printStackTrace();
                System.exit(1);
            }
        } else if ("app".equals(mode)) {
            Thread server = new Thread(() -> ReservationServer.main(new String[0]), "ReservationServer-Main");
            server.setDaemon(true);
            server.start();
            SwingUtilities.invokeLater(ReservationClient::new);
        } else {
            System.err.println("Usage : java -jar ReservationSalles.jar [server|client|test]");
            System.exit(2);
        }
    }
}
