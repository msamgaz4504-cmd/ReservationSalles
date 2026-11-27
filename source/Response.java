import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

public class Response implements Serializable {
    private static final long serialVersionUID = 1L;
    public boolean success;
    public String message;
    public int userId;
    public String userName;
    public String role;
    public List<String[]> rows = new ArrayList<>();
    public String[] stats;
    public Response(boolean success, String message) {
        this.success = success;
        this.message = message;
    }
}
