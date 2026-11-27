import java.io.*;
import java.net.*;
import java.sql.*;
import java.util.UUID;
import java.util.concurrent.*;

public class ReservationServer {
    public static final int PORT = 5000;
    public static void main(String[] args) {
        try {
            Class.forName("org.hsqldb.jdbcDriver");
            DatabaseConnection.initialize();
            ExecutorService pool=Executors.newCachedThreadPool();
            try (ServerSocket server=new ServerSocket(PORT)) {
                server.setReuseAddress(true);
                System.out.println("Serveur actif sur le port "+PORT);
                while(true) {
                    Socket socket=server.accept();
                    pool.execute(new ClientHandler(socket));
                }
            }
        } catch(Exception ex) {
            System.err.println("Impossible de demarrer le serveur : "+ex.getMessage());
        }
    }
}
class ClientHandler implements Runnable {
    private final Socket socket;
    ClientHandler(Socket socket) { this.socket=socket; }
    @Override
    public void run() {
        String token=UUID.randomUUID().toString();
        try (Socket connection=socket;
             ObjectOutputStream out=new ObjectOutputStream(connection.getOutputStream());
             ObjectInputStream in=new ObjectInputStream(connection.getInputStream())) {
            out.flush();
            while(true) {
                Object object=in.readObject();
                if(!(object instanceof Request)) break;
                Response response=ReservationService.handle((Request)object,token);
                out.writeObject(response);
                out.flush();
                out.reset();
            }
        } catch (EOFException | SocketException ignored) {
        } catch(Exception ex) {
            System.err.println("Client : "+ex.getMessage());
        } finally {
            ReservationService.unregister(token);
        }
    }
}
