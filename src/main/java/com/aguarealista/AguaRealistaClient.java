package com.aguarealista;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.Entity;
import net.minecraft.fluid.FlowableFluid;
import net.minecraft.fluid.FluidState;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.registry.tag.FluidTags;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.math.random.Random;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Agua Realista: efectos de particulas del lado del cliente.
 * - Salpicaduras proporcionales a la velocidad al entrar al agua.
 * - Espuma/chispas en corrientes de agua que fluye.
 * - Neblina y rocio en la base de las cascadas.
 * - Estela al nadar o mover entidades por el agua.
 */
public class AguaRealistaClient implements ClientModInitializer {

    // ---- Ajustes (cambialos y recompila) ----
    private static final int RADIO = 14;              // radio de busqueda alrededor del jugador
    private static final int MUESTRAS_POR_TICK = 220; // mas = mas efectos y mas consumo
    private static final double DISTANCIA_ENTIDADES = 48.0;
    private static final double INTENSIDAD = 1.0;     // multiplicador general de particulas

    private final Set<Integer> enAguaAntes = new HashSet<>();
    private final Map<Integer, Double> velYAntes = new HashMap<>();
    private final Random azar = Random.create();

    @Override
    public void onInitializeClient() {
        ClientTickEvents.END_WORLD_TICK.register(this::tick);
    }

    private void tick(ClientWorld world) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.isPaused()) return;

        efectosDeCorrientes(world, mc.player.getBlockPos());
        efectosDeEntidades(world, mc.player);
    }

    // ------------------------------------------------------------------
    // Corrientes y cascadas
    // ------------------------------------------------------------------
    private void efectosDeCorrientes(ClientWorld world, BlockPos centro) {
        BlockPos.Mutable pos = new BlockPos.Mutable();
        for (int i = 0; i < MUESTRAS_POR_TICK * INTENSIDAD; i++) {
            pos.set(
                centro.getX() + azar.nextBetween(-RADIO, RADIO),
                centro.getY() + azar.nextBetween(-RADIO / 2, RADIO / 2),
                centro.getZ() + azar.nextBetween(-RADIO, RADIO)
            );

            FluidState fs = world.getFluidState(pos);
            if (fs.isEmpty() || !fs.isIn(FluidTags.WATER)) continue;

            boolean cayendo = fs.contains(FlowableFluid.FALLING) && fs.get(FlowableFluid.FALLING);
            boolean quieta = fs.isStill();

            double x = pos.getX() + azar.nextDouble();
            double z = pos.getZ() + azar.nextDouble();
            double ySuperficie = pos.getY() + fs.getHeight(world, pos);

            if (cayendo) {
                // Gotas en la columna de agua que cae
                if (azar.nextInt(3) == 0) {
                    world.addParticle(ParticleTypes.FALLING_WATER,
                        x, pos.getY() + azar.nextDouble(), z, 0, -0.1, 0);
                }
                // Neblina y salpicadura donde la cascada toca agua quieta o el suelo
                BlockPos abajo = pos.down();
                FluidState fsAbajo = world.getFluidState(abajo);
                boolean impacto = fsAbajo.isEmpty()
                    ? !world.getBlockState(abajo).isAir()
                    : !(fsAbajo.contains(FlowableFluid.FALLING) && fsAbajo.get(FlowableFluid.FALLING));
                if (impacto) {
                    for (int k = 0; k < 3; k++) {
                        world.addParticle(ParticleTypes.SPLASH,
                            x, pos.getY() + 0.1, z,
                            (azar.nextDouble() - 0.5) * 0.25, 0.15 + azar.nextDouble() * 0.2,
                            (azar.nextDouble() - 0.5) * 0.25);
                    }
                    if (azar.nextInt(2) == 0) {
                        world.addParticle(ParticleTypes.CLOUD,
                            x, pos.getY() + 0.3, z,
                            (azar.nextDouble() - 0.5) * 0.05, 0.04, (azar.nextDouble() - 0.5) * 0.05);
                    }
                }
            } else if (!quieta) {
                // Agua que fluye: espuma que sigue la direccion de la corriente
                Vec3d flujo = fs.getVelocity(world, pos);
                if (flujo.lengthSquared() > 1.0E-4 && world.getFluidState(pos.up()).isEmpty()) {
                    if (azar.nextInt(4) == 0) {
                        world.addParticle(ParticleTypes.SPLASH,
                            x, ySuperficie + 0.02, z,
                            flujo.x * 0.2, 0.03 + azar.nextDouble() * 0.04, flujo.z * 0.2);
                    }
                    if (azar.nextInt(10) == 0) {
                        world.addParticle(ParticleTypes.BUBBLE_POP,
                            x, ySuperficie + 0.02, z,
                            flujo.x * 0.1, 0.01, flujo.z * 0.1);
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------------
    // Entidades: salpicadura al entrar y estela al moverse
    // ------------------------------------------------------------------
    private void efectosDeEntidades(ClientWorld world, Entity jugador) {
        Set<Integer> ahora = new HashSet<>();
        Map<Integer, Double> velYAhora = new HashMap<>();

        for (Entity e : world.getEntities()) {
            if (e.isSpectator()) continue;
            if (e.squaredDistanceTo(jugador) > DISTANCIA_ENTIDADES * DISTANCIA_ENTIDADES) continue;

            int id = e.getId();
            double vy = e.getVelocity().y;
            velYAhora.put(id, vy);

            if (!e.isTouchingWater()) continue;
            ahora.add(id);

            double x = e.getX();
            double z = e.getZ();
            double y = e.getY() + e.getHeight() * 0.5;

            if (!enAguaAntes.contains(id)) {
                // Impacto: la fuerza depende de la caida (usa la velocidad vertical del tick anterior)
                double vImpacto = Math.abs(velYAntes.getOrDefault(id, vy));
                double fuerza = Math.min(vImpacto, 2.0);
                int cantidad = (int) ((8 + fuerza * 45) * INTENSIDAD);
                salpicadura(world, x, y, z, e.getWidth(), fuerza, cantidad);
            } else {
                // Estela al moverse
                Vec3d v = e.getVelocity();
                double rapidez = Math.sqrt(v.x * v.x + v.z * v.z);
                if (rapidez > 0.04 && azar.nextInt(2) == 0) {
                    world.addParticle(ParticleTypes.SPLASH,
                        x + (azar.nextDouble() - 0.5) * e.getWidth(), y, z + (azar.nextDouble() - 0.5) * e.getWidth(),
                        -v.x * 0.3, 0.05 + azar.nextDouble() * 0.05, -v.z * 0.3);
                }
                if (rapidez > 0.08 && azar.nextInt(3) == 0) {
                    world.addParticle(ParticleTypes.BUBBLE,
                        x, y, z, -v.x * 0.2, 0.02, -v.z * 0.2);
                }
            }
        }

        // Salida del agua: gotas que caen
        for (Integer id : enAguaAntes) {
            if (ahora.contains(id)) continue;
            Entity e = world.getEntityById(id);
            if (e == null || e.isTouchingWater()) continue;
            for (int k = 0; k < 6 * INTENSIDAD; k++) {
                world.addParticle(ParticleTypes.FALLING_WATER,
                    e.getX() + (azar.nextDouble() - 0.5) * e.getWidth(),
                    e.getY() + azar.nextDouble() * e.getHeight(),
                    e.getZ() + (azar.nextDouble() - 0.5) * e.getWidth(),
                    0, -0.05, 0);
            }
        }

        enAguaAntes.clear();
        enAguaAntes.addAll(ahora);
        velYAntes.clear();
        velYAntes.putAll(velYAhora);
    }

    private void salpicadura(ClientWorld world, double x, double y, double z,
                             double ancho, double fuerza, int cantidad) {
        for (int i = 0; i < cantidad; i++) {
            double ang = azar.nextDouble() * Math.PI * 2;
            double radio = azar.nextDouble() * ancho;
            double vh = 0.05 + azar.nextDouble() * 0.15 * (1 + fuerza);
            double vv = 0.1 + azar.nextDouble() * 0.3 * (1 + fuerza);
            world.addParticle(ParticleTypes.SPLASH,
                x + Math.cos(ang) * radio, y, z + Math.sin(ang) * radio,
                Math.cos(ang) * vh, vv, Math.sin(ang) * vh);
            if (i % 3 == 0) {
                world.addParticle(ParticleTypes.FALLING_WATER,
                    x + Math.cos(ang) * radio, y + 0.3, z + Math.sin(ang) * radio,
                    Math.cos(ang) * vh * 0.5, vv * 0.8, Math.sin(ang) * vh * 0.5);
            }
        }
        if (fuerza > 0.6) {
            for (int i = 0; i < 12; i++) {
                world.addParticle(ParticleTypes.BUBBLE,
                    x + (azar.nextDouble() - 0.5), y - 0.3, z + (azar.nextDouble() - 0.5),
                    0, 0.1, 0);
            }
        }
    }
}
