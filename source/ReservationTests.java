import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import java.nio.file.*;

public class ReservationTests {
    static class TestClient implements AutoCloseable {
        Socket socket;
        ObjectOutputStream out;
        ObjectInputStream in;
        TestClient() throws Exception {
            socket=new Socket("127.0.0.1",5000);
            socket.setSoTimeout(10000);
            out=new ObjectOutputStream(socket.getOutputStream());
            out.flush();
            in=new ObjectInputStream(socket.getInputStream());
        }
        synchronized Response call(Request r) throws Exception {
            out.writeObject(r);out.flush();out.reset();
            return (Response)in.readObject();
        }
        Response login(String email,String pass) throws Exception {
            Request request=new Request("login");request.email=email;request.password=pass;
            return call(request);
        }
        @Override public void close() throws Exception {socket.close();}
    }
    private static void check(boolean condition,String name) {
        if(!condition)throw new IllegalStateException("ECHEC : "+name);
        System.out.println("OK : "+name);
    }
    private static Request booking(int roomId,String date,String time,String end,String reason) {
        Request r=new Request("addReservation");r.roomId=roomId;r.date=date;r.start=time;r.end=end;r.reason=reason;
        return r;
    }
    public static void main(String[] args) throws Exception {
        try (TestClient a=new TestClient();TestClient b=new TestClient();TestClient c=new TestClient()) {
            check(!a.login("faux@ensa.ma","incorrect").success,"Authentification refusee");
            check(a.login("admin@ensa.ma","admin123").success,"Authentification administrateur");
            check(b.login("etudiant1@ensa.ma","123456").success,"Authentification utilisateur 1");
            check(c.login("etudiant2@ensa.ma","123456").success,"Authentification utilisateur 2");
            Response roomCheck=a.call(new Request("rooms"));System.out.println("ROOMS: "+roomCheck.success+" "+roomCheck.message+" "+roomCheck.rows.size());check(roomCheck.rows.size()>=3,"Consultation des salles");
            check(a.call(new Request("stats")).stats.length==5,"Tableau de bord");
            String date="2098-12-29";
            Request room=new Request("addRoom");
            room.name="Salle Test "+System.currentTimeMillis();room.description="Test";room.capacity=10;room.available=true;
            check(a.call(room).success,"Ajout salle administrateur");
            int roomId=-1;
            for(String[] row:a.call(new Request("rooms")).rows)if(row[1].equals(room.name))roomId=Integer.parseInt(row[0]);
            check(roomId>0,"Salle ajoutee presente en base");
            Request updateRoom=new Request("editRoom");updateRoom.id=roomId;updateRoom.name=room.name;updateRoom.description="Reunion";updateRoom.capacity=12;updateRoom.available=true;
            check(a.call(updateRoom).success,"Modification salle");
            final int testRoom=roomId;
            ExecutorService executor=Executors.newFixedThreadPool(3);
            CountDownLatch gate=new CountDownLatch(1);
            TestClient[] clients={a,b,c};
            List<Future<Response>> futures=new ArrayList<>();
            for(int i=0;i<3;i++) {
                final int id=i;
                futures.add(executor.submit(()->{
                    gate.await();
                    return clients[id].call(booking(testRoom,date,"10:00","11:00","Concurrence "+id));
                }));
            }
            gate.countDown();
            int accepted=0;
            for(Future<Response> future:futures)if(future.get().success)accepted++;
            executor.shutdown();
            check(accepted==1,"Trois clients simultanes : une seule reservation acceptee");
            Response all=a.call(new Request("reservations"));
            int reservationId=-1;
            for(String[] row:all.rows)if(row[2].equals(room.name) && row[3].equals(date) && row[4].startsWith("10:00"))reservationId=Integer.parseInt(row[0]);
            check(reservationId>=0,"Reservation JDBC retrouvee");
            Request modify=new Request("editReservation");modify.id=reservationId;modify.roomId=roomId;modify.date=date;modify.start="11:00";modify.end="12:00";modify.reason="Reservation modifiee";
            check(a.call(modify).success,"Modification reservation");
            Request csv=new Request("exportCsv");check(a.call(csv).success && Files.exists(Paths.get("exports/reservations.csv")),"Export CSV");
            check(a.call(new Request("saveBinary")).success && Files.exists(Paths.get("exports/reservations.bin")),"Serialisation binaire");
            check(a.call(new Request("readBinary")).success,"Lecture de la sauvegarde");
            Request cancel=new Request("cancelReservation");cancel.id=reservationId;
            check(a.call(cancel).success,"Annulation reservation");
            Request delete=new Request("deleteReservation");delete.id=reservationId;
            check(a.call(delete).success,"Suppression reservation");
            Request delRoom=new Request("deleteRoom");delRoom.id=roomId;
            check(a.call(delRoom).success,"Suppression salle");
            check(Files.exists(Paths.get("logs.txt")),"Journal logs.txt");
        }
        TestClient lost=new TestClient();
        check(lost.login("admin@ensa.ma","admin123").success,"Connexion avant coupure");
        lost.close();
        boolean disconnected=false;
        try {lost.call(new Request("stats"));}catch(Exception ex){disconnected=true;}
        check(disconnected,"Detection de perte de connexion TCP");
        System.out.println("TOUS LES TESTS SONT REUSSIS");
    }
}
