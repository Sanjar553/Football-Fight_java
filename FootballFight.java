import module java.base;
import module java.desktop;
import java.util.List;
import javax.swing.Timer;

public class FootballFight {

    void main() {
        SwingUtilities.invokeLater(() -> {
            var frame = new JFrame("3D Football Fight - Java 25");
            var game = new Game();
            frame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
            frame.add(game);
            frame.pack();
            frame.setLocationRelativeTo(null);
            frame.setVisible(true);
            game.requestFocusInWindow();
        });
    }

    record V(double x, double y, double z) {
        V add(V o) { return new V(x + o.x, y + o.y, z + o.z); }
        V sub(V o) { return new V(x - o.x, y - o.y, z - o.z); }
        V mul(double k) { return new V(x * k, y * k, z * k); }
        double dot(V o) { return x * o.x + y * o.y + z * o.z; }
        V cross(V o) { return new V(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x); }
        double len() { return Math.sqrt(dot(this)); }
        V norm() { double l = len(); return l < 1e-6 ? new V(0, 0, 0) : mul(1 / l); }
    }

    enum Cam {
        TOP("TEPADAN", new V(0, 85, 12)),
        RIGHT("O'NGDAN", new V(90, 45, 0)),
        LEFT("CHAPDAN", new V(-90, 45, 0));

        final String title;
        final V eye;
        Cam(String title, V eye) { this.title = title; this.eye = eye; }
    }

    static class Player {
        final V home;
        final boolean blue;
        boolean keeper;
        V pos, dir;
        double hp, down, cooldown, punch, dash, walk;

        Player(double x, double z, boolean blue) {
            home = new V(x, 0, z);
            this.blue = blue;
            reset();
        }

        void reset() {
            pos = home;
            dir = new V(blue ? 1 : -1, 0, 0);
            hp = 100;
            down = cooldown = punch = dash = 0;
        }
    }

    record Item(double depth, Consumer<Graphics2D> paint) {}

    enum Sfx {
        KICK(160, 0.09), HIT(90, 0.12), GOAL(660, 0.7), WHISTLE(1800, 0.35);

        private Clip clip;

        Sfx(double hz, double seconds) {
            try {
                var format = new AudioFormat(22050, 8, 1, true, false);
                byte[] data = new byte[(int) (22050 * seconds)];
                for (int i = 0; i < data.length; i++) {
                    double fade = 1 - (double) i / data.length;
                    data[i] = (byte) (Math.sin(2 * Math.PI * hz * i / 22050) * 60 * fade);
                }
                clip = AudioSystem.getClip();
                clip.open(format, data, 0, data.length);
            } catch (LineUnavailableException | IllegalArgumentException e) {
                clip = null; // ovoz qurilmasi yo'q bo'lsa, o'yin ovozsiz ishlaydi
            }
        }

        void play() {
            if (clip == null) return;
            clip.stop();
            clip.setFramePosition(0);
            clip.start();
        }
    }

    static class Stats {
        final int[] shots = new int[2];
        final int[] knockouts = new int[2];
        final int[] saves = new int[2];

        static int team(Player p) { return p.blue ? 0 : 1; }

        void clear() {
            Arrays.fill(shots, 0);
            Arrays.fill(knockouts, 0);
            Arrays.fill(saves, 0);
        }
    }

    enum Level {
        EASY("OSON", 0.85, 0.012),
        NORMAL("O'RTA", 1.0, 0.025),
        HARD("QIYIN", 1.2, 0.05);

        final String title;
        final double speed, aggression;
        Level(String title, double speed, double aggression) {
            this.title = title;
            this.speed = speed;
            this.aggression = aggression;
        }
    }

    static class Spark {
        V pos, vel;
        double life;
        final Color color;

        Spark(V pos, V vel, double life, Color color) {
            this.pos = pos;
            this.vel = vel;
            this.life = life;
            this.color = color;
        }
    }

    static class Effects {
        final List<Spark> sparks = new ArrayList<>();
        final Random random = new Random();
        String banner = "";
        double bannerTime, shake;

        void burst(V at, Color color, int count, double power) {
            for (int i = 0; i < count; i++) {
                V v = new V(random.nextDouble() - 0.5, random.nextDouble(), random.nextDouble() - 0.5);
                sparks.add(new Spark(at, v.mul(power), 0.4 + random.nextDouble(), color));
            }
        }

        void announce(String text) {
            banner = text;
            bannerTime = 2;
        }

        void update(double dt) {
            bannerTime -= dt;
            shake = Math.max(0, shake - dt * 30);
            for (Spark s : sparks) {
                s.life -= dt;
                s.vel = s.vel.add(new V(0, -25 * dt, 0));
                s.pos = s.pos.add(s.vel.mul(dt));
            }
            sparks.removeIf(s -> s.life <= 0 || s.pos.y < 0);
        }

        void clear() {
            sparks.clear();
            bannerTime = shake = 0;
        }
    }

    static class Game extends JPanel {
        static final double DT = 0.016;
        final List<Player> players = new ArrayList<>();
        final Set<Integer> keys = new HashSet<>();
        Player me;
        V ball, vel, eye = Cam.TOP.eye, fwd, right, up;
        Cam cam = Cam.TOP;
        int blueScore, redScore;
        double time;
        final Effects fx = new Effects();
        final Stats stats = new Stats();
        boolean menu = true, muted;
        int minutes = 3;
        Level level = Level.NORMAL;
        boolean paused;
        double stamina = 100;

        Game() {
            setPreferredSize(new Dimension(1200, 750));
            setFocusable(true);
            for (double[] p : new double[][]{{-8, 0}, {-22, -14}, {-22, 14}, {-42, 0}}) {
                players.add(new Player(p[0], p[1], true));
                players.add(new Player(-p[0], p[1], false));
            }
            for (boolean blue : new boolean[]{true, false}) {
                var keeper = new Player(blue ? -47 : 47, 0, blue);
                keeper.keeper = true;
                players.add(keeper);
            }
            restart();
            addKeyListener(new KeyAdapter() {
                @Override public void keyPressed(KeyEvent e) {
                    if (keys.add(e.getKeyCode())) press(e.getKeyCode());
                }
                @Override public void keyReleased(KeyEvent e) { keys.remove(e.getKeyCode()); }
            });
            addFocusListener(new FocusAdapter() {
                @Override public void focusLost(FocusEvent e) { keys.clear(); }
            });
            new Timer(16, _ -> { update(); repaint(); }).start();
        }

        void restart() {
            blueScore = redScore = 0;
            time = minutes * 60;
            stats.clear();
            stamina = 100;
            paused = false;
            fx.clear();
            me = players.getFirst();
            kickoff();
        }

        void kickoff() {
            players.forEach(Player::reset);
            ball = new V(0, 1, 0);
            vel = new V(0, 0, 0);
        }

        void sound(Sfx sfx) {
            if (!muted) sfx.play();
        }

        void press(int key) {
            if (key == KeyEvent.VK_M) muted = !muted;
            if (key == KeyEvent.VK_ESCAPE) menu = true;
            if (menu) {
                switch (key) {
                    case KeyEvent.VK_ENTER -> {
                        restart();
                        menu = false;
                        sound(Sfx.WHISTLE);
                    }
                    case KeyEvent.VK_LEFT -> minutes = Math.max(1, minutes - 1);
                    case KeyEvent.VK_RIGHT -> minutes = Math.min(10, minutes + 1);
                    case KeyEvent.VK_4 -> level = Level.EASY;
                    case KeyEvent.VK_5 -> level = Level.NORMAL;
                    case KeyEvent.VK_6 -> level = Level.HARD;
                    default -> {}
                }
                return;
            }
            boolean action = key == KeyEvent.VK_SPACE || key == KeyEvent.VK_J
                    || key == KeyEvent.VK_K || key == KeyEvent.VK_Q;
            if (action && (paused || time <= 0)) return;
            switch (key) {
                case KeyEvent.VK_1 -> cam = Cam.TOP;
                case KeyEvent.VK_2 -> cam = Cam.RIGHT;
                case KeyEvent.VK_3 -> cam = Cam.LEFT;
                case KeyEvent.VK_R -> restart();
                case KeyEvent.VK_SPACE -> kick(me);
                case KeyEvent.VK_J -> punch(me);
                case KeyEvent.VK_K -> {
                    if (me.cooldown <= 0 && me.down <= 0 && stamina >= 25) {
                        me.dash = 0.25;
                        me.cooldown = 0.8;
                        stamina -= 25;
                    }
                }
                case KeyEvent.VK_Q -> superShot();
                case KeyEvent.VK_P -> paused = !paused;
                case KeyEvent.VK_4 -> level = Level.EASY;
                case KeyEvent.VK_5 -> level = Level.NORMAL;
                case KeyEvent.VK_6 -> level = Level.HARD;
                case KeyEvent.VK_E -> me = players.stream()
                        .filter(p -> p.blue && !p.keeper && p != me && p.down <= 0)
                        .min(Comparator.comparingDouble(p -> flat(ball.sub(p.pos)).len()))
                        .orElse(me);
                default -> {}
            }
        }

        static V flat(V v) { return new V(v.x, 0, v.z); }

        void superShot() {
            if (stamina < 60 || me.down > 0 || flat(ball.sub(me.pos)).len() > 3.5 || ball.y > 4) return;
            stamina -= 60;
            V aim = new V(50, 0, 0).sub(flat(ball)).norm();
            me.dir = aim;
            vel = aim.mul(75).add(new V(0, 7, 0));
            fx.burst(ball, Color.ORANGE, 50, 18);
            fx.shake = 8;
            fx.announce("SUPER ZARBA!");
        }

        void kick(Player p) {
            V d = flat(ball.sub(p.pos));
            if (p.down > 0 || d.len() > 3.5 || ball.y > 4) return;
            vel = p.dir.mul(45).add(new V(0, 9, 0));
            stats.shots[Stats.team(p)]++;
            sound(Sfx.KICK);
        }

        void punch(Player p) {
            if (p.down > 0 || p.cooldown > 0) return;
            p.cooldown = 0.5;
            p.punch = 0.2;
            for (Player o : players) {
                V d = o.pos.sub(p.pos);
                if (o.blue != p.blue && o.down <= 0 && d.len() < 3.8 && d.norm().dot(p.dir) > 0.4) {
                    hit(o, 25, d.norm());
                }
            }
        }

        void hit(Player o, double damage, V push) {
            o.hp -= damage;
            o.pos = o.pos.add(push.mul(1.5));
            fx.burst(o.pos.add(new V(0, 3, 0)), Color.YELLOW, 14, 10);
            fx.shake = 4;
            sound(Sfx.HIT);
            if (o.hp <= 0) {
                fx.announce("NOKAUT!");
                stats.knockouts[1 - Stats.team(o)]++;
            }
            if (o.hp <= 0) o.down = 3;
        }

        void update() {
            eye = eye.add(cam.eye.sub(eye).mul(0.08));
            if (menu || paused) return;
            fx.update(DT);
            if (time <= 0) return;
            time -= DT;
            if (time <= 0) sound(Sfx.WHISTLE);
            stamina = Math.min(100, stamina + 12 * DT);
            for (Player p : players) {
                p.cooldown -= DT;
                p.punch -= DT;
                if (p.down > 0) {
                    p.down -= DT;
                    if (p.down <= 0) p.hp = 100;
                    continue;
                }
                V move = p == me ? input() : think(p);
                double speed = p == me ? 15 : p.blue ? 10 : 10.5 * level.speed;
                if (move.len() > 0) {
                    p.dir = move.norm();
                    p.pos = p.pos.add(p.dir.mul(speed * DT));
                    p.walk += DT * 14;
                }
                if (p.dash > 0) {
                    p.dash -= DT;
                    p.pos = p.pos.add(p.dir.mul(35 * DT));
                    for (Player o : players) {
                        if (o.blue != p.blue && o.down <= 0 && o.pos.sub(p.pos).len() < 2.5) {
                            hit(o, 40, p.dir);
                            p.dash = 0;
                        }
                    }
                }
                p.pos = new V(Math.clamp(p.pos.x, -52, 52), 0, Math.clamp(p.pos.z, -31, 31));
                // to'pni olib yurish
                if (p.keeper) save(p);
                if (!p.keeper && flat(ball.sub(p.pos)).len() < 2 && ball.y < 2.5 && vel.len() < 30) {
                    vel = p.dir.mul(speed * 1.15);
                }
            }
            separate();
            moveBall();
        }

        void save(Player p) {
            int side = p.blue ? 1 : -1;
            if (flat(ball.sub(p.pos)).len() > 2.8 || ball.y > 5) return;
            if (vel.x * side < -25) {
                vel = new V(-vel.x * 0.4, 8, vel.z * 0.5 + (Math.random() - 0.5) * 20);
                stats.saves[Stats.team(p)]++;
                fx.burst(ball, Color.WHITE, 20, 12);
                fx.announce("SEYV!");
                sound(Sfx.KICK);
            } else if (vel.len() < 30) {
                p.dir = new V(side, 0, (Math.random() - 0.5)).norm();
                kick(p);
            }
        }

        V guard(Player p) {
            V target = new V(p.home.x, 0, Math.clamp(ball.z, -6, 6));
            if (Math.abs(ball.x - p.home.x) < 9 && Math.abs(ball.z) < 12) target = flat(ball);
            V d = target.sub(p.pos);
            return d.len() < 0.5 ? new V(0, 0, 0) : d.norm();
        }

        void separate() {
            for (Player a : players) {
                for (Player b : players) {
                    V d = a.pos.sub(b.pos);
                    if (a != b && a.down <= 0 && b.down <= 0 && d.len() < 1.8) {
                        a.pos = a.pos.add(d.norm().mul((1.8 - d.len()) / 2));
                    }
                }
            }
        }

        V input() {
            V f = switch (cam) {
                case TOP -> new V(0, 0, -1);
                case RIGHT -> new V(-1, 0, 0);
                case LEFT -> new V(1, 0, 0);
            };
            V r = new V(-f.z, 0, f.x);
            V m = new V(0, 0, 0);
            if (held(KeyEvent.VK_W, KeyEvent.VK_UP)) m = m.add(f);
            if (held(KeyEvent.VK_S, KeyEvent.VK_DOWN)) m = m.sub(f);
            if (held(KeyEvent.VK_D, KeyEvent.VK_RIGHT)) m = m.add(r);
            if (held(KeyEvent.VK_A, KeyEvent.VK_LEFT)) m = m.sub(r);
            return m;
        }

        boolean held(int a, int b) { return keys.contains(a) || keys.contains(b); }

        V think(Player p) {
            if (p.keeper) return guard(p);
            int side = p.blue ? 1 : -1;
            // yaqin raqibga zarba
            for (Player o : players) {
                V d = o.pos.sub(p.pos);
                if (o.blue != p.blue && o.down <= 0 && d.len() < 3 && Math.random() < (p.blue ? 0.025 : level.aggression)) {
                    p.dir = d.norm();
                    punch(p);
                }
            }
            double mine = flat(ball.sub(p.pos)).len();
            boolean chaser = players.stream().noneMatch(o -> o != p && o != me && !o.keeper && o.blue == p.blue
                    && o.down <= 0 && flat(ball.sub(o.pos)).len() < mine);
            V target;
            if (chaser) {
                V goal = new V(50 * side, 0, 0);
                target = flat(ball).sub(goal.sub(flat(ball)).norm().mul(1.2));
                if (mine < 3 && (ball.x * side > 18 || Math.random() < 0.01)) {
                    p.dir = goal.sub(flat(ball)).norm();
                    kick(p);
                }
            } else {
                target = new V(p.home.x + ball.x * 0.5, 0, p.home.z + ball.z * 0.3);
            }
            V d = target.sub(p.pos);
            return d.len() < 0.5 ? new V(0, 0, 0) : d.norm();
        }

        void moveBall() {
            vel = vel.add(new V(0, -30 * DT, 0));
            ball = ball.add(vel.mul(DT));
            double x = ball.x, y = ball.y, z = ball.z, vx = vel.x * 0.99, vy = vel.y, vz = vel.z * 0.99;
            if (y < 1) { y = 1; vy = Math.abs(vy) * 0.55; }
            if (Math.abs(z) > 31) { z = Math.copySign(31, z); vz = -vz; }
            if (Math.abs(x) > 50) {
                if (Math.abs(z) < 7 && y < 6) {
                    if (x > 0) blueScore++; else redScore++;
                    fx.burst(ball, x > 0 ? Color.CYAN : Color.PINK, 120, 25);
                    fx.announce("GOOOL!");
                    sound(Sfx.GOAL);
                    kickoff();
                    return;
                }
                x = Math.copySign(50, x);
                vx = -vx;
            }
            ball = new V(x, y, z);
            vel = new V(vx, vy, vz);
        }

        // ---------- 3D chizish ----------

        double depth(V p) { return p.sub(eye).dot(fwd); }

        Point project(V p) {
            V d = p.sub(eye);
            double k = scale(depth(p));
            return new Point((int) (getWidth() / 2.0 + d.dot(right) * k),
                    (int) (getHeight() / 2.0 - d.dot(up) * k));
        }

        double scale(double depth) {
            return Math.min(getWidth(), getHeight() * 1.5) * 0.7 / Math.max(depth, 1);
        }

        Polygon polygon(V... pts) {
            var poly = new Polygon();
            for (V v : pts) {
                Point s = project(v);
                poly.addPoint(s.x, s.y);
            }
            return poly;
        }

        void line(Graphics2D g, V a, V b) {
            Point p = project(a), q = project(b);
            g.drawLine(p.x, p.y, q.x, q.y);
        }

        void cube(List<Item> items, V c, V dir, double len, double height, double width, Color color) {
            V f = dir.mul(len / 2), s = new V(-dir.z, 0, dir.x).mul(width / 2), h = new V(0, height / 2, 0);
            V[] v = new V[8];
            for (int i = 0; i < 8; i++) {
                v[i] = c.add(f.mul((i & 1) == 0 ? -1 : 1))
                        .add(h.mul((i & 2) == 0 ? -1 : 1))
                        .add(s.mul((i & 4) == 0 ? -1 : 1));
            }
            int[][] faces = {{0, 1, 3, 2}, {4, 5, 7, 6}, {0, 1, 5, 4}, {2, 3, 7, 6}, {0, 2, 6, 4}, {1, 3, 7, 5}};
            double[] light = {0.75, 0.85, 0.5, 1.0, 0.65, 0.9};
            for (int i = 0; i < 6; i++) {
                V[] q = new V[4];
                double sum = 0;
                for (int j = 0; j < 4; j++) {
                    q[j] = v[faces[i][j]];
                    sum += depth(q[j]);
                }
                double l = light[i];
                var shade = new Color((int) (color.getRed() * l), (int) (color.getGreen() * l), (int) (color.getBlue() * l));
                items.add(new Item(sum / 4, g -> {
                    g.setColor(shade);
                    g.fillPolygon(polygon(q));
                }));
            }
        }

        void drawPlayer(List<Item> items, Player p) {
            Color shirt = p.blue ? new Color(40, 100, 240) : new Color(225, 50, 50);
            Color skin = new Color(240, 195, 150);
            V d = p.dir, s = new V(-d.z, 0, d.x);
            if (p.down > 0) {
                cube(items, p.pos.add(new V(0, 0.5, 0)), d, 3.5, 0.8, 1.4, shirt);
                cube(items, p.pos.add(d.mul(2.3)).add(new V(0, 0.5, 0)), d, 0.9, 0.9, 0.9, skin);
                return;
            }
            double swing = Math.sin(p.walk) * 0.5;
            for (int side : new int[]{-1, 1}) {
                cube(items, p.pos.add(s.mul(0.4 * side)).add(d.mul(swing * side)).add(new V(0, 0.8, 0)),
                        d, 0.6, 1.6, 0.6, Color.DARK_GRAY);
                double reach = side == 1 && p.punch > 0 ? 1.5 : 0.1;
                cube(items, p.pos.add(s.mul(1.05 * side)).add(d.mul(reach)).add(new V(0, 2.6, 0)),
                        d, reach > 1 ? 1.8 : 0.5, 0.5, 0.45, skin);
            }
            cube(items, p.pos.add(new V(0, 2.4, 0)), d, 0.9, 1.6, 1.6, shirt);
            cube(items, p.pos.add(new V(0, 3.75, 0)), d, 0.9, 0.9, 0.9, skin);
        }

        @Override protected void paintComponent(Graphics graphics) {
            super.paintComponent(graphics);
            var g = (Graphics2D) graphics;
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            fwd = eye.mul(-1).norm();
            right = fwd.cross(new V(0, 1, 0)).norm();
            up = right.cross(fwd);

            g.setColor(new Color(20, 25, 45));
            g.fillRect(0, 0, getWidth(), getHeight());
            var shaken = (Graphics2D) g.create();
            if (fx.shake > 0 && !paused) {
                g.translate(fx.random.nextGaussian() * fx.shake / 2, fx.random.nextGaussian() * fx.shake / 2);
            }
            drawStands(g);
            for (int i = 0; i < 10; i++) {
                double a = -50 + i * 10;
                g.setColor(i % 2 == 0 ? new Color(40, 140, 60) : new Color(48, 158, 70));
                g.fillPolygon(polygon(new V(a, 0, -32), new V(a + 10, 0, -32), new V(a + 10, 0, 32), new V(a, 0, 32)));
            }
            g.setColor(Color.WHITE);
            g.setStroke(new BasicStroke(2));
            g.drawPolygon(polygon(new V(-50, 0, -32), new V(50, 0, -32), new V(50, 0, 32), new V(-50, 0, 32)));
            line(g, new V(0, 0, -32), new V(0, 0, 32));
            for (int i = 0; i < 40; i++) {
                double a = i * Math.PI / 20, b = (i + 1) * Math.PI / 20;
                line(g, new V(Math.cos(a) * 9, 0, Math.sin(a) * 9), new V(Math.cos(b) * 9, 0, Math.sin(b) * 9));
            }
            for (int s : new int[]{-1, 1}) {
                g.drawPolygon(polygon(new V(50 * s, 0, -16), new V(36 * s, 0, -16), new V(36 * s, 0, 16), new V(50 * s, 0, 16)));
            }
            // boshqarilayotgan o'yinchi va to'p soyasi
            g.setColor(Color.YELLOW);
            Point m = project(me.pos);
            int r = (int) (1.8 * scale(depth(me.pos)));
            g.drawOval(m.x - r, m.y - r / 2, r * 2, r);
            g.setColor(new Color(0, 0, 0, 90));
            Point sh = project(new V(ball.x, 0, ball.z));
            int sr = (int) (scale(depth(ball)));
            g.fillOval(sh.x - sr, sh.y - sr / 2, sr * 2, sr);

            var items = new ArrayList<Item>();
            drawNets(g);
            V ahead = new V(1, 0, 0);
            for (int s : new int[]{-1, 1}) {
                for (int z : new int[]{-7, 7}) {
                    cube(items, new V(50 * s, 3, z), ahead, 0.5, 6, 0.5, Color.WHITE);
                }
                cube(items, new V(50 * s, 6, 0), ahead, 0.5, 0.5, 14.5, Color.WHITE);
            }
            players.forEach(p -> drawPlayer(items, p));
            items.add(new Item(depth(ball), g2 -> {
                Point b = project(ball);
                int br = (int) scale(depth(ball));
                g2.setPaint(new GradientPaint(b.x - br, b.y - br, Color.WHITE, b.x + br, b.y + br, Color.GRAY));
                g2.fillOval(b.x - br, b.y - br, br * 2, br * 2);
                g2.setColor(Color.BLACK);
                g2.drawOval(b.x - br, b.y - br, br * 2, br * 2);
            }));
            items.sort(Comparator.comparingDouble(Item::depth).reversed());
            items.forEach(i -> i.paint().accept(g));

            for (Player p : players) {
                Point top = project(p.pos.add(new V(0, 5.2, 0)));
                g.setColor(Color.BLACK);
                g.fillRect(top.x - 16, top.y, 32, 5);
                g.setColor(p.hp > 40 ? Color.GREEN : Color.ORANGE);
                g.fillRect(top.x - 16, top.y, (int) (32 * Math.max(p.hp, 0) / 100), 5);
            }
            drawSparks(g);
            g.setTransform(shaken.getTransform());
            shaken.dispose();
            hud(g);
            drawStamina(g);
            drawMinimap(g);
            drawBanner(g);
            if (time <= 0) drawStats(g);
            if (menu) drawMenu(g);
        }

        void center(Graphics2D g, String text, int y, int size, Color color) {
            g.setFont(new Font("SansSerif", Font.BOLD, size));
            g.setColor(color);
            g.drawString(text, (getWidth() - g.getFontMetrics().stringWidth(text)) / 2, y);
        }

        void drawStats(Graphics2D g) {
            int y = getHeight() / 2 + 50;
            g.setColor(new Color(0, 0, 0, 190));
            g.fillRoundRect(getWidth() / 2 - 240, y - 30, 480, 150, 20, 20);
            center(g, "Zarbalar   %d : %d".formatted(stats.shots[0], stats.shots[1]), y, 20, Color.WHITE);
            center(g, "Nokautlar   %d : %d".formatted(stats.knockouts[0], stats.knockouts[1]), y + 30, 20, Color.WHITE);
            center(g, "Seyvlar   %d : %d".formatted(stats.saves[0], stats.saves[1]), y + 60, 20, Color.WHITE);
            center(g, "R qayta o'ynash | ESC menyu", y + 100, 18, Color.YELLOW);
        }

        void drawMenu(Graphics2D g) {
            g.setColor(new Color(5, 10, 30, 225));
            g.fillRect(0, 0, getWidth(), getHeight());
            int mid = getHeight() / 2;
            center(g, "3D FOOTBALL FIGHT", mid - 150, 60, Color.YELLOW);
            center(g, "ENTER - o'yinni boshlash", mid - 50, 28, Color.WHITE);
            center(g, "Davomiyligi: < " + minutes + " daqiqa >  (chap/o'ng strelka)", mid, 22, Color.CYAN);
            center(g, "Daraja: " + level.title + "  (4 oson, 5 o'rta, 6 qiyin)", mid + 40, 22, Color.CYAN);
            center(g, "Ovoz: " + (muted ? "O'CHIQ" : "YONIQ") + "  (M)", mid + 80, 22, Color.CYAN);
            center(g, "O'yin ichida ESC - menyuga qaytish (yangi o'yin boshlanadi)", mid + 140, 16, Color.GRAY);
        }

        void drawStands(Graphics2D g) {
            Color[] shirts = {Color.RED, Color.BLUE, Color.YELLOW, Color.WHITE, Color.ORANGE};
            for (int side : new int[]{-1, 1}) {
                for (int row = 0; row < 4; row++) {
                    double near = (35 + row * 3) * side, far = (38 + row * 3) * side, h = row * 1.5;
                    g.setColor(row % 2 == 0 ? new Color(75, 80, 95) : new Color(95, 100, 115));
                    g.fillPolygon(polygon(new V(-52, h, near), new V(52, h, near),
                            new V(52, h + 1.5, far), new V(-52, h + 1.5, far)));
                    for (int i = 0; i < 50; i++) {
                        double jump = fx.bannerTime > 0 ? Math.abs(Math.sin(time * 12 + i)) : 0;
                        V seat = new V(-50 + i * 2.04, h + 1.8 + jump, (near + far) / 2);
                        Point c = project(seat);
                        int size = Math.max(2, (int) (0.9 * scale(depth(seat))));
                        g.setColor(shirts[(i * 7 + row * 3) % shirts.length]);
                        g.fillOval(c.x - size / 2, c.y - size / 2, size, size);
                    }
                }
            }
        }

        void drawNets(Graphics2D g) {
            g.setColor(new Color(255, 255, 255, 80));
            g.setStroke(new BasicStroke(1));
            for (int s : new int[]{-1, 1}) {
                double front = 50 * s, back = 55 * s;
                for (int z = -7; z <= 7; z += 2) {
                    line(g, new V(front, 6, z), new V(back, 4, z));
                    line(g, new V(back, 4, z), new V(back, 0, z));
                }
                for (int y = 0; y <= 4; y++) {
                    line(g, new V(back, y, -7), new V(back, y, 7));
                }
            }
            g.setStroke(new BasicStroke(2));
        }

        void drawSparks(Graphics2D g) {
            for (Spark s : fx.sparks) {
                Point c = project(s.pos);
                int size = Math.max(2, (int) (0.4 * scale(depth(s.pos))));
                g.setColor(s.color);
                g.fillOval(c.x - size / 2, c.y - size / 2, size, size);
            }
        }

        void drawStamina(Graphics2D g) {
            g.setColor(Color.DARK_GRAY);
            g.fillRoundRect(20, 72, 200, 12, 8, 8);
            g.setColor(stamina >= 60 ? Color.ORANGE : Color.CYAN);
            g.fillRoundRect(20, 72, (int) (stamina * 2), 12, 8, 8);
            g.setColor(Color.WHITE);
            g.drawString("Kuch  |  Daraja: " + level.title + " (4/5/6)", 230, 83);
            g.drawString("Q super zarba | P pauza", 20, getHeight() - 35);
        }

        void drawMinimap(Graphics2D g) {
            int w = 200, h = 128, left = getWidth() - w - 15, top = 15;
            g.setColor(new Color(0, 90, 30, 200));
            g.fillRect(left, top, w, h);
            g.setColor(Color.WHITE);
            g.drawRect(left, top, w, h);
            g.drawLine(left + w / 2, top, left + w / 2, top + h);
            for (Player p : players) {
                g.setColor(p == me ? Color.YELLOW : p.blue ? Color.BLUE : Color.RED);
                g.fillOval(left + (int) ((p.pos.x + 52) / 104 * w) - 4,
                        top + (int) ((p.pos.z + 32) / 64 * h) - 4, 8, 8);
            }
            g.setColor(Color.WHITE);
            g.fillOval(left + (int) ((ball.x + 52) / 104 * w) - 3,
                    top + (int) ((ball.z + 32) / 64 * h) - 3, 6, 6);
        }

        void drawBanner(Graphics2D g) {
            String text = paused ? "PAUZA" : time > 0 && fx.bannerTime > 0 ? fx.banner : "";
            g.setFont(new Font("SansSerif", Font.BOLD, 56));
            int x = getWidth() / 2 - g.getFontMetrics().stringWidth(text) / 2;
            g.setColor(Color.BLACK);
            g.drawString(text, x + 3, getHeight() / 3 + 3);
            g.setColor(Color.YELLOW);
            g.drawString(text, x, getHeight() / 3);
        }

        void hud(Graphics2D g) {
            g.setColor(Color.WHITE);
            g.setFont(new Font("SansSerif", Font.BOLD, 24));
            int t = (int) Math.ceil(Math.max(time, 0));
            g.drawString("KO'K %d : %d QIZIL    %d:%02d".formatted(blueScore, redScore, t / 60, t % 60), 20, 35);
            g.setFont(new Font("SansSerif", Font.PLAIN, 15));
            g.drawString("Kamera: " + cam.title + "  (1 tepadan, 2 o'ngdan, 3 chapdan)", 20, 60);
            g.drawString("WASD yurish | SPACE tepish | J musht | K hujum | E o'yinchi almashtirish | R qayta",
                    20, getHeight() - 15);
            if (time <= 0) {
                g.setFont(new Font("SansSerif", Font.BOLD, 48));
                String result = blueScore > redScore ? "SIZ YUTDINGIZ!" : blueScore < redScore ? "QIZILLAR YUTDI" : "DURRANG";
                g.drawString(result, getWidth() / 2 - g.getFontMetrics().stringWidth(result) / 2, getHeight() / 2);
            }
        }
    }
}
