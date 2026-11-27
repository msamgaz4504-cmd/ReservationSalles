import java.io.Serializable;

public class Request implements Serializable {
    private static final long serialVersionUID = 1L;
    public String action;
    public String email;
    public String password;
    public int userId;
    public int id;
    public int roomId;
    public String name;
    public String description;
    public int capacity;
    public boolean available;
    public String date;
    public String start;
    public String end;
    public String reason;
    public String status;
    public String search;
    public Request(String action) { this.action = action; }
}
