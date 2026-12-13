package com.example.avatartest;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.SurfaceHolder;
import android.view.SurfaceView;

import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Pantalla de pruebas: fondo azul + avatar + joystick + boton de salto.
 * Nada mas. Sin menu, sin inicio de partida, sin enemigos, sin nivel.
 */
public class GameView extends SurfaceView implements SurfaceHolder.Callback, Runnable {

    // ---------------------------------------------------------------- ajustes
    private static final int COLOR_FONDO = 0xFF2D7DD2;

    private static final float SUELO_Y = 0.66f;        // altura del suelo (fraccion de la pantalla)
    private static final float ALTO_AVATAR = 0.30f;    // alto del avatar (fraccion de la pantalla)
    private static final float VELOCIDAD = 0.55f;      // pantallas de alto por segundo
    private static final float ALTO_SALTO = 0.28f;     // altura maxima del salto (fraccion de la pantalla)
    private static final float TIEMPO_SUBIDA = 0.36f;  // segundos hasta el punto mas alto
    private static final float CORTE_SALTO = 0.50f;    // al soltar el boton se recorta la subida
    private static final float BUFFER_SALTO = 0.12f;   // se recuerda el toque un instante antes de aterrizar
    private static final float ANTICIPACION = 0.06f;   // tiempo del cuadro "agachado" al despegar
    private static final float TIEMPO_ATERRIZAJE = 0.09f;
    private static final float TIEMPO_CUADRO_CORRER = 0.085f;
    private static final float ZONA_MUERTA = 0.30f;    // joystick

    // ---------------------------------------------------------------- sprites
    private final Bitmap idle;
    private final Bitmap[] correr = new Bitmap[5];
    private final Bitmap[] salto = new Bitmap[5];
    private final int altoVisibleIdle;

    // ---------------------------------------------------------------- hilo
    private final SurfaceHolder holder;
    private Thread hilo;
    private volatile boolean corriendo = false;
    private volatile boolean superficieLista = false;
    private volatile boolean actividadActiva = false;

    // ---------------------------------------------------------------- entrada
    private volatile float ejeX = 0f;
    private volatile float perillaX = 0f;     // posicion de la perilla (px)
    private volatile float perillaY = 0f;
    private volatile boolean joystickActivo = false;
    private volatile boolean saltoPulsado = false;
    private final AtomicBoolean saltoSolicitado = new AtomicBoolean(false);
    private int punteroJoystick = -1;
    private int punteroSalto = -1;

    // ---------------------------------------------------------------- layout (px)
    private volatile int ancho = 0;
    private volatile int alto = 0;
    private volatile float joyCx, joyCy, joyR, perillaR;
    private volatile float btnCx, btnCy, btnR;
    private float escalaSprite;
    private float sueloY;
    private float velocidad, gravedad, velSalto;
    private int layoutAncho = -1;
    private int layoutAlto = -1;

    // ---------------------------------------------------------------- estado del avatar
    private float x, y;
    private float vy = 0f;
    private boolean enSuelo = true;
    private boolean mirandoDerecha = true;
    private boolean colocado = false;
    private float tiempoSalto = 0f;
    private float tiempoAterrizaje = 0f;
    private float bufferSalto = 0f;
    private float tiempoCorrer = 0f;
    private boolean moviendose = false;

    // ---------------------------------------------------------------- pinturas
    private final Paint pintorSprite = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint pintorRelleno = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pintorBorde = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pintorTexto = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF destino = new RectF();

    public GameView(Context context) {
        super(context);
        holder = getHolder();
        holder.addCallback(this);
        setFocusable(true);

        idle = cargar("idle");
        for (int i = 0; i < 5; i++) {
            correr[i] = cargar("run_" + i);
            salto[i] = cargar("jump_" + i);
        }
        altoVisibleIdle = medirAltoVisible(idle);

        pintorBorde.setStyle(Paint.Style.STROKE);
        pintorTexto.setTextAlign(Paint.Align.CENTER);
        pintorTexto.setFakeBoldText(true);
    }

    private Bitmap cargar(String nombre) {
        try (InputStream in = getContext().getAssets().open("sprites/" + nombre + ".png")) {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inScaled = false;
            return BitmapFactory.decodeStream(in, null, o);
        } catch (IOException e) {
            throw new RuntimeException("No se pudo cargar sprite " + nombre, e);
        }
    }

    /** Alto en pixeles del dibujo (sin el margen transparente de arriba). */
    private static int medirAltoVisible(Bitmap b) {
        int w = b.getWidth();
        int h = b.getHeight();
        int[] px = new int[w * h];
        b.getPixels(px, 0, w, 0, 0, w, h);
        for (int row = 0; row < h; row++) {
            for (int col = 0; col < w; col++) {
                if ((px[row * w + col] >>> 24) > 16) {
                    return h - row;
                }
            }
        }
        return h;
    }

    // ================================================================ ciclo de vida
    public void resumeGame() {
        actividadActiva = true;
        iniciarSiListo();
    }

    public void pauseGame() {
        actividadActiva = false;
        detener();
        soltarTodo();
    }

    @Override
    public void surfaceCreated(SurfaceHolder h) {
        superficieLista = true;
        iniciarSiListo();
    }

    @Override
    public void surfaceChanged(SurfaceHolder h, int format, int w, int hh) {
        ancho = w;
        alto = hh;
    }

    @Override
    public void surfaceDestroyed(SurfaceHolder h) {
        superficieLista = false;
        detener();
    }

    private synchronized void iniciarSiListo() {
        if (corriendo || !superficieLista || !actividadActiva) {
            return;
        }
        corriendo = true;
        hilo = new Thread(this, "bucle-juego");
        hilo.start();
    }

    private synchronized void detener() {
        corriendo = false;
        if (hilo != null) {
            try {
                hilo.join();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            hilo = null;
        }
    }

    // ================================================================ bucle
    @Override
    public void run() {
        long previo = System.nanoTime();
        while (corriendo) {
            long ahora = System.nanoTime();
            float dt = (ahora - previo) / 1_000_000_000f;
            previo = ahora;
            if (dt > 0.05f) {
                dt = 0.05f;
            }

            actualizar(dt);

            Canvas c = null;
            try {
                c = holder.lockCanvas();
                if (c != null) {
                    dibujar(c);
                }
            } finally {
                if (c != null) {
                    holder.unlockCanvasAndPost(c);
                }
            }

            long restante = 16_000_000L - (System.nanoTime() - ahora);
            if (restante > 0) {
                try {
                    Thread.sleep(restante / 1_000_000L, (int) (restante % 1_000_000L));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
    }

    // ================================================================ layout
    private void calcularLayout(int w, int h) {
        layoutAncho = w;
        layoutAlto = h;

        float margen = h * 0.06f;
        joyR = h * 0.14f;
        perillaR = h * 0.065f;
        joyCx = margen + joyR + h * 0.03f;
        joyCy = h - margen - joyR;

        btnR = h * 0.12f;
        btnCx = w - margen - btnR - h * 0.05f;
        btnCy = h - margen - btnR - h * 0.02f;

        sueloY = h * SUELO_Y;
        escalaSprite = (h * ALTO_AVATAR) / altoVisibleIdle;
        velocidad = h * VELOCIDAD;
        float alturaSalto = h * ALTO_SALTO;
        gravedad = 2f * alturaSalto / (TIEMPO_SUBIDA * TIEMPO_SUBIDA);
        velSalto = gravedad * TIEMPO_SUBIDA;

        if (!joystickActivo) {
            perillaX = joyCx;
            perillaY = joyCy;
        }

        if (!colocado) {
            x = w * 0.5f;
            y = sueloY;
            colocado = true;
        } else if (enSuelo) {
            y = sueloY;
        }
    }

    // ================================================================ logica
    private void actualizar(float dt) {
        int w = ancho;
        int h = alto;
        if (w <= 0 || h <= 0) {
            return;
        }
        if (w != layoutAncho || h != layoutAlto) {
            calcularLayout(w, h);
        }

        // --- movimiento horizontal
        float eje = ejeX;
        int dir = 0;
        if (eje > ZONA_MUERTA) {
            dir = 1;
        } else if (eje < -ZONA_MUERTA) {
            dir = -1;
        }
        moviendose = dir != 0;
        if (moviendose) {
            mirandoDerecha = dir > 0;
        }
        x += dir * velocidad * dt;
        float limite = h * 0.12f;
        if (x < limite) {
            x = limite;
        }
        if (x > w - limite) {
            x = w - limite;
        }

        // --- salto
        if (saltoSolicitado.getAndSet(false)) {
            bufferSalto = BUFFER_SALTO;
        }
        if (bufferSalto > 0f) {
            bufferSalto -= dt;
        }
        if (enSuelo && bufferSalto > 0f) {
            vy = -velSalto;
            enSuelo = false;
            tiempoSalto = 0f;
            bufferSalto = 0f;
            tiempoAterrizaje = 0f;
        }

        if (!enSuelo) {
            tiempoSalto += dt;
            if (!saltoPulsado && vy < -velSalto * CORTE_SALTO) {
                vy = -velSalto * CORTE_SALTO;
            }
            vy += gravedad * dt;
            y += vy * dt;
            if (y >= sueloY) {
                y = sueloY;
                vy = 0f;
                enSuelo = true;
                tiempoAterrizaje = TIEMPO_ATERRIZAJE;
            }
        } else if (tiempoAterrizaje > 0f) {
            tiempoAterrizaje -= dt;
        }

        // --- animacion de correr
        if (enSuelo && moviendose) {
            tiempoCorrer += dt;
        } else {
            tiempoCorrer = 0f;
        }
    }

    private Bitmap elegirCuadro() {
        if (!enSuelo) {
            if (tiempoSalto < ANTICIPACION) {
                return salto[0];            // agachado / anticipacion
            }
            float v = vy / velSalto;        // -1 subiendo ... +1 cayendo
            if (v < -0.45f) {
                return salto[1];            // despegue
            }
            if (v > 0.45f) {
                return salto[3];            // caida
            }
            return salto[2];                // punto mas alto
        }
        if (tiempoAterrizaje > 0f) {
            return salto[4];                // impacto
        }
        if (moviendose) {
            int i = (int) (tiempoCorrer / TIEMPO_CUADRO_CORRER) % 5;
            return correr[i];
        }
        return idle;
    }

    // ================================================================ dibujo
    private void dibujar(Canvas c) {
        c.drawColor(COLOR_FONDO);
        if (layoutAncho <= 0) {
            return;
        }

        // avatar
        Bitmap f = elegirCuadro();
        float dw = f.getWidth() * escalaSprite;
        float dh = f.getHeight() * escalaSprite;
        destino.set(x - dw / 2f, y - dh, x + dw / 2f, y);
        c.save();
        if (!mirandoDerecha) {
            c.scale(-1f, 1f, x, 0f);
        }
        c.drawBitmap(f, null, destino, pintorSprite);
        c.restore();

        dibujarControles(c);
    }

    private void dibujarControles(Canvas c) {
        float trazo = alto * 0.006f;
        pintorBorde.setStrokeWidth(trazo);

        // joystick: base
        pintorRelleno.setColor(0xFFFFFFFF);
        pintorRelleno.setAlpha(joystickActivo ? 60 : 38);
        c.drawCircle(joyCx, joyCy, joyR, pintorRelleno);
        pintorBorde.setColor(0xFFFFFFFF);
        pintorBorde.setAlpha(150);
        c.drawCircle(joyCx, joyCy, joyR, pintorBorde);

        // joystick: perilla
        pintorRelleno.setColor(0xFFFFFFFF);
        pintorRelleno.setAlpha(joystickActivo ? 190 : 120);
        c.drawCircle(perillaX, perillaY, perillaR, pintorRelleno);

        // boton de salto
        pintorRelleno.setColor(0xFFFFFFFF);
        pintorRelleno.setAlpha(saltoPulsado ? 150 : 50);
        c.drawCircle(btnCx, btnCy, btnR, pintorRelleno);
        pintorBorde.setColor(0xFFFFFFFF);
        pintorBorde.setAlpha(170);
        c.drawCircle(btnCx, btnCy, btnR, pintorBorde);

        pintorTexto.setColor(0xFFFFFFFF);
        pintorTexto.setAlpha(saltoPulsado ? 255 : 220);
        pintorTexto.setTextSize(alto * 0.05f);
        float centroTexto = btnCy - (pintorTexto.ascent() + pintorTexto.descent()) / 2f;
        c.drawText("SALTO", btnCx, centroTexto, pintorTexto);
    }

    // ================================================================ tactil
    @Override
    public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_POINTER_DOWN: {
                int idx = e.getActionIndex();
                int id = e.getPointerId(idx);
                float px = e.getX(idx);
                float py = e.getY(idx);
                if (punteroSalto == -1 && dentroBotonSalto(px, py)) {
                    punteroSalto = id;
                    saltoPulsado = true;
                    saltoSolicitado.set(true);
                } else if (punteroJoystick == -1 && px < ancho * 0.5f) {
                    punteroJoystick = id;
                    joystickActivo = true;
                    moverJoystick(px, py);
                }
                break;
            }
            case MotionEvent.ACTION_MOVE: {
                for (int i = 0; i < e.getPointerCount(); i++) {
                    if (e.getPointerId(i) == punteroJoystick) {
                        moverJoystick(e.getX(i), e.getY(i));
                    }
                }
                break;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_POINTER_UP: {
                soltarPuntero(e.getPointerId(e.getActionIndex()));
                break;
            }
            case MotionEvent.ACTION_CANCEL: {
                soltarTodo();
                break;
            }
            default:
                break;
        }
        return true;
    }

    private boolean dentroBotonSalto(float px, float py) {
        float dx = px - btnCx;
        float dy = py - btnCy;
        float r = btnR * 1.4f;
        return dx * dx + dy * dy <= r * r;
    }

    private void moverJoystick(float px, float py) {
        if (joyR <= 0f) {
            return;
        }
        float dx = px - joyCx;
        float dy = py - joyCy;
        float dist = (float) Math.sqrt(dx * dx + dy * dy);
        if (dist > joyR) {
            dx = dx / dist * joyR;
            dy = dy / dist * joyR;
        }
        perillaX = joyCx + dx;
        perillaY = joyCy + dy;
        ejeX = dx / joyR;
    }

    private void soltarPuntero(int id) {
        if (id == punteroJoystick) {
            punteroJoystick = -1;
            joystickActivo = false;
            ejeX = 0f;
            perillaX = joyCx;
            perillaY = joyCy;
        }
        if (id == punteroSalto) {
            punteroSalto = -1;
            saltoPulsado = false;
        }
    }

    private void soltarTodo() {
        punteroJoystick = -1;
        punteroSalto = -1;
        joystickActivo = false;
        saltoPulsado = false;
        ejeX = 0f;
        perillaX = joyCx;
        perillaY = joyCy;
    }
}
