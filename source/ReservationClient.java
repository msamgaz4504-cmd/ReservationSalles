import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.awt.event.*;
import java.io.*;
import java.net.*;
import java.time.LocalDate;
import java.util.*;
import java.util.function.Consumer;

public class ReservationClient extends JFrame {
    private Socket socket;
    private ObjectOutputStream output;
    private ObjectInputStream input;
    private String role="";
    private String user="";
    private int userId;
    private JPanel container=new JPanel(new CardLayout());
    private JTextField email=new JTextField(20);
    private JPasswordField password=new JPasswordField(20);
    private JLabel status=new JLabel("Connectez-vous au serveur configure dans client.properties.");
    private JLabel stats=new JLabel(" ");
    private JTextField search=new JTextField(16);
    private DefaultTableModel reservationModel=new DefaultTableModel(new String[]{"ID","Utilisateur","Salle","Date","Debut","Fin","Motif","Statut"},0) {
        @Override public boolean isCellEditable(int r,int c){return false;}
    };
    private DefaultTableModel roomModel=new DefaultTableModel(new String[]{"ID","Nom","Type","Capacite","Disponible"},0) {
        @Override public boolean isCellEditable(int r,int c){return false;}
    };
    private JTable reservationTable=new JTable(reservationModel);
    private JTable roomTable=new JTable(roomModel);
    private JPanel roomActions=new JPanel(new FlowLayout(FlowLayout.LEFT));
    private final Object networkLock=new Object();

    public ReservationClient() {
        super("Reservation de salles - ENSA Safi");
        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        setSize(1040,650);
        setMinimumSize(new Dimension(800,520));
        setLocationRelativeTo(null);
        createLogin();
        createDashboard();
        add(container);
        ((CardLayout)container.getLayout()).show(container,"login");
        addWindowListener(new WindowAdapter(){@Override public void windowClosing(WindowEvent e){closeConnection();}});
        setVisible(true);
    }
    private void createLogin() {
        JPanel main=new JPanel(new GridBagLayout());
        JPanel form=new JPanel(new GridLayout(0,2,12,12));
        form.setBorder(BorderFactory.createTitledBorder("Authentification"));
        form.add(new JLabel("Email :"));form.add(email);
        form.add(new JLabel("Mot de passe :"));form.add(password);
        JButton connect=new JButton("Se connecter");
        connect.addActionListener(e -> login());
        password.addActionListener(e -> login());
        form.add(new JLabel("Serveur : client.properties"));form.add(connect);
        JPanel box=new JPanel(new BorderLayout(0,12));
        box.add(form,BorderLayout.CENTER);
        box.add(status,BorderLayout.SOUTH);
        main.add(box);
        container.add(main,"login");
    }
    private JButton button(String title,Runnable run) {
        JButton b=new JButton(title);
        b.addActionListener(e -> run.run());
        return b;
    }
    private void createDashboard() {
        JPanel main=new JPanel(new BorderLayout(8,8));
        main.setBorder(BorderFactory.createEmptyBorder(12,12,12,12));
        JPanel header=new JPanel(new BorderLayout());
        JLabel title=new JLabel("Gestion des reservations de salles");
        title.setFont(title.getFont().deriveFont(Font.BOLD,20f));
        header.add(title,BorderLayout.NORTH);
        header.add(stats,BorderLayout.CENTER);
        main.add(header,BorderLayout.NORTH);
        JTabbedPane tabs=new JTabbedPane();
        JPanel reservations=new JPanel(new BorderLayout(6,6));
        JPanel top=new JPanel(new FlowLayout(FlowLayout.LEFT));
        top.add(new JLabel("Recherche :"));top.add(search);
        top.add(button("Rechercher",this::refreshReservations));
        top.add(button("Actualiser",this::refreshAll));
        top.add(button("Ajouter",()->reservationDialog(false)));
        top.add(button("Modifier",()->reservationDialog(true)));
        top.add(button("Annuler",()->changeReservation("cancelReservation")));
        top.add(button("Supprimer",()->changeReservation("deleteReservation")));
        reservations.add(top,BorderLayout.NORTH);
        reservationTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        reservationTable.setAutoCreateRowSorter(true);
        reservations.add(new JScrollPane(reservationTable),BorderLayout.CENTER);
        tabs.addTab("Reservations",reservations);
        JPanel rooms=new JPanel(new BorderLayout(6,6));
        JPanel roomTop=new JPanel(new BorderLayout());
        roomTop.add(new JLabel("Liste des salles et disponibilite"),BorderLayout.WEST);
        roomActions.add(button("Ajouter salle",()->roomDialog(false)));
        roomActions.add(button("Modifier salle",()->roomDialog(true)));
        roomActions.add(button("Supprimer salle",this::deleteRoom));
        roomTop.add(roomActions,BorderLayout.CENTER);
        rooms.add(roomTop,BorderLayout.NORTH);
        roomTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        roomTable.setAutoCreateRowSorter(true);
        rooms.add(new JScrollPane(roomTable),BorderLayout.CENTER);
        tabs.addTab("Salles",rooms);
        JPanel files=new JPanel(new FlowLayout(FlowLayout.LEFT,10,12));
        files.add(button("Exporter CSV",()->execute(new Request("exportCsv"),this::showMessage)));
        files.add(button("Sauvegarder en binaire",()->execute(new Request("saveBinary"),this::showMessage)));
        files.add(button("Lire le fichier binaire",()->execute(new Request("readBinary"),r->{
            if(r.success){
                StringBuilder b=new StringBuilder(r.message+"\n\n");
                for(String[] row:r.rows)b.append(String.join(" | ",row)).append('\n');
                JTextArea area=new JTextArea(b.toString(),20,80);
                area.setEditable(false);
                JOptionPane.showMessageDialog(this,new JScrollPane(area),"Lecture de sauvegarde",JOptionPane.INFORMATION_MESSAGE);
            } else showMessage(r);
        })));
        tabs.addTab("Fichiers",files);
        main.add(tabs,BorderLayout.CENTER);
        JPanel footer=new JPanel(new FlowLayout(FlowLayout.RIGHT));
        footer.add(button("Deconnexion",()->{
            closeConnection();
            ((CardLayout)container.getLayout()).show(container,"login");
            status.setText("Deconnecte. Reconnectez-vous.");
        }));
        main.add(footer,BorderLayout.SOUTH);
        container.add(main,"dashboard");
    }
    private void showMessage(Response r) {
        JOptionPane.showMessageDialog(this,r.message,r.success?"Information":"Erreur",r.success?JOptionPane.INFORMATION_MESSAGE:JOptionPane.ERROR_MESSAGE);
    }
    private void closeConnection() {
        synchronized(networkLock) {
            try { if(socket!=null)socket.close(); } catch(IOException ignored) { }
            socket=null;input=null;output=null;
        }
    }
    private Response exchange(Request request) throws IOException,ClassNotFoundException {
        synchronized(networkLock) {
            if(socket==null || socket.isClosed()) {
                socket=new Socket();
                Properties configuration = new Properties();
                try (InputStream stream = new FileInputStream("client.properties")) {
                    configuration.load(stream);
                }
                String host = configuration.getProperty("server.host", "127.0.0.1").trim();
                int port = Integer.parseInt(configuration.getProperty("server.port", "5000").trim());
                socket.connect(new InetSocketAddress(host,port),2500);
                socket.setSoTimeout(10000);
                output=new ObjectOutputStream(socket.getOutputStream());
                output.flush();
                input=new ObjectInputStream(socket.getInputStream());
            }
            output.writeObject(request);
            output.flush();
            output.reset();
            return (Response)input.readObject();
        }
    }
    private void execute(Request request,Consumer<Response> onDone) {
        setCursor(Cursor.getPredefinedCursor(Cursor.WAIT_CURSOR));
        new SwingWorker<Response,Void>() {
            @Override protected Response doInBackground() {
                try { return exchange(request); }
                catch(Exception ex) {
                    closeConnection();
                    return new Response(false,"Connexion au serveur perdue ou impossible : "+ex.getMessage());
                }
            }
            @Override protected void done() {
                setCursor(Cursor.getDefaultCursor());
                try {
                    Response response=get();
                    onDone.accept(response);
                    if(!response.success && response.message.startsWith("Connexion au serveur")) {
                        ((CardLayout)container.getLayout()).show(container,"login");
                        status.setText("Serveur inaccessible. Verifiez son demarrage et reconnectez-vous.");
                    }
                } catch(Exception ex) { JOptionPane.showMessageDialog(ReservationClient.this,ex.getMessage()); }
            }
        }.execute();
    }
    private void login() {
        Request request=new Request("login");
        request.email=email.getText().trim();
        request.password=new String(password.getPassword());
        closeConnection();
        execute(request,r->{
            if(r.success) {
                role=r.role;user=r.userName;userId=r.userId;
                roomActions.setVisible("ADMIN".equals(role));
                ((CardLayout)container.getLayout()).show(container,"dashboard");
                refreshAll();
            } else status.setText(r.message);
        });
    }
    private void refreshAll() { refreshRooms();refreshReservations();refreshStats(); }
    private void refreshRooms() {
        execute(new Request("rooms"),r->{
            if(!r.success) {showMessage(r);return;}
            roomModel.setRowCount(0);
            for(String[] row:r.rows)roomModel.addRow(row);
        });
    }
    private void refreshReservations() {
        Request request=new Request("reservations");request.search=search.getText();
        execute(request,r->{
            if(!r.success) {showMessage(r);return;}
            reservationModel.setRowCount(0);
            for(String[] row:r.rows)reservationModel.addRow(row);
        });
    }
    private void refreshStats() {
        execute(new Request("stats"),r->{
            if(r.success && r.stats!=null)stats.setText("Utilisateur : "+user+" ("+role+")     |     Salles : "+r.stats[0]+"     |     Salles disponibles : "+r.stats[1]+"     |     Reservations : "+r.stats[2]+"     |     Actives : "+r.stats[3]+"     |     Annulees : "+r.stats[4]);
        });
    }
    private int selectedId(JTable table) {
        int index=table.getSelectedRow();
        if(index<0) {JOptionPane.showMessageDialog(this,"Selectionnez une ligne.");return -1;}
        return Integer.parseInt(table.getValueAt(index,0).toString());
    }
    private String selected(JTable table,int column) {
        int index=table.getSelectedRow();
        return index<0?"":table.getValueAt(index,column).toString();
    }
    private void reservationDialog(boolean edit) {
        int id=edit?selectedId(reservationTable):0;
        if(edit && id<0)return;
        if(roomModel.getRowCount()==0) {JOptionPane.showMessageDialog(this,"Actualisez la liste des salles.");return;}
        java.util.List<String> names=new ArrayList<>();
        java.util.List<Integer> ids=new ArrayList<>();
        for(int i=0;i<roomModel.getRowCount();i++) {
            if(!"Oui".equals(roomModel.getValueAt(i,4)) && !edit)continue;
            ids.add(Integer.parseInt(roomModel.getValueAt(i,0).toString()));
            names.add(roomModel.getValueAt(i,1)+" (ID "+roomModel.getValueAt(i,0)+")");
        }
        if(names.isEmpty()) {JOptionPane.showMessageDialog(this,"Aucune salle disponible.");return;}
        JComboBox<String> room=new JComboBox<>(names.toArray(new String[0]));
        JTextField date=new JTextField(edit?selected(reservationTable,3):LocalDate.now().plusDays(1).toString());
        JTextField start=new JTextField(edit?selected(reservationTable,4).substring(0,5):"09:00");
        JTextField end=new JTextField(edit?selected(reservationTable,5).substring(0,5):"10:00");
        JTextField reason=new JTextField(edit?selected(reservationTable,6):"");
        if(edit) {
            String roomName=selected(reservationTable,2);
            for(int i=0;i<names.size();i++)if(names.get(i).startsWith(roomName+" (ID "))room.setSelectedIndex(i);
        }
        JPanel form=new JPanel(new GridLayout(0,2,8,8));
        form.add(new JLabel("Salle :"));form.add(room);
        form.add(new JLabel("Date (AAAA-MM-JJ) :"));form.add(date);
        form.add(new JLabel("Debut (HH:MM) :"));form.add(start);
        form.add(new JLabel("Fin (HH:MM) :"));form.add(end);
        form.add(new JLabel("Motif :"));form.add(reason);
        if(JOptionPane.showConfirmDialog(this,form,edit?"Modifier reservation":"Ajouter reservation",JOptionPane.OK_CANCEL_OPTION)!=JOptionPane.OK_OPTION)return;
        Request request=new Request(edit?"editReservation":"addReservation");
        request.id=id;request.roomId=ids.get(room.getSelectedIndex());
        request.date=date.getText().trim();request.start=start.getText().trim();request.end=end.getText().trim();request.reason=reason.getText().trim();
        execute(request,r->{showMessage(r);if(r.success)refreshAll();});
    }
    private void changeReservation(String action) {
        int id=selectedId(reservationTable);if(id<0)return;
        if(JOptionPane.showConfirmDialog(this,"Confirmer l'operation sur la reservation "+id+" ?","Confirmation",JOptionPane.YES_NO_OPTION)!=JOptionPane.YES_OPTION)return;
        Request r=new Request(action);r.id=id;
        execute(r,result->{showMessage(result);if(result.success)refreshAll();});
    }
    private void roomDialog(boolean edit) {
        int id=edit?selectedId(roomTable):0;if(edit && id<0)return;
        JTextField name=new JTextField(edit?selected(roomTable,1):"");
        JTextField type=new JTextField(edit?selected(roomTable,2):"");
        JTextField capacity=new JTextField(edit?selected(roomTable,3):"30");
        JCheckBox available=new JCheckBox("Disponible",!edit || "Oui".equals(selected(roomTable,4)));
        JPanel form=new JPanel(new GridLayout(0,2,8,8));
        form.add(new JLabel("Nom :"));form.add(name);
        form.add(new JLabel("Type :"));form.add(type);
        form.add(new JLabel("Capacite :"));form.add(capacity);
        form.add(new JLabel("Disponibilite :"));form.add(available);
        if(JOptionPane.showConfirmDialog(this,form,edit?"Modifier salle":"Ajouter salle",JOptionPane.OK_CANCEL_OPTION)!=JOptionPane.OK_OPTION)return;
        Request r=new Request(edit?"editRoom":"addRoom");r.id=id;
        r.name=name.getText();r.description=type.getText();r.available=available.isSelected();
        try {r.capacity=Integer.parseInt(capacity.getText().trim());}
        catch(NumberFormatException ex){JOptionPane.showMessageDialog(this,"Capacite invalide.");return;}
        execute(r,result->{showMessage(result);if(result.success)refreshAll();});
    }
    private void deleteRoom() {
        int id=selectedId(roomTable);if(id<0)return;
        if(JOptionPane.showConfirmDialog(this,"Supprimer cette salle ?","Confirmation",JOptionPane.YES_NO_OPTION)!=JOptionPane.YES_OPTION)return;
        Request r=new Request("deleteRoom");r.id=id;
        execute(r,result->{showMessage(result);if(result.success)refreshAll();});
    }
    public static void main(String[] args) {
        SwingUtilities.invokeLater(ReservationClient::new);
    }
}
