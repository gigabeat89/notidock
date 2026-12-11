package local.droplet.poc;

interface IPencilMenuService {
    boolean setEnabled(boolean enabled) = 0;
    boolean setHeadsUpEnabled(boolean enabled) = 1;
    void destroy() = 16777114;
}
