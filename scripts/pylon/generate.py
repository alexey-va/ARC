"""Rebuild ARC's read-only item and fluid recipe index from the verified Pylon release."""

import argparse
from collections import Counter
from fractions import Fraction
import hashlib
import json
from math import ceil
from pathlib import Path
import re
from zipfile import ZipFile

import yaml


ROOT = Path(__file__).resolve().parents[2]
RESOURCES = ROOT / "src/main/resources/pylon"
PYLON_SHA256 = "56ab1425b334efcbe66f2cbe195e08026c311b91fac3eee55195a183021c8017"
WITHOUT_RECIPE = {"pylon:copper_pipe_assembly"}

# Keep the actual choice key. A representative oak plank would imply that oak is required.
LABELS = {
    "#minecraft:planks": "Любые доски",
    "#minecraft:logs": "Любое бревно",
    "#minecraft:fence_gates": "Любая калитка",
    "#minecraft:wooden_fences": "Любой деревянный забор",
    "#minecraft:stone_buttons": "Любая каменная кнопка",
    "#minecraft:wooden_slabs": "Любая деревянная плита",
    "#minecraft:wool_carpets": "Ковёр любого цвета",
    "#minecraft:wool": "Шерсть любого цвета",
    "#minecraft:coals": "Уголь или древесный уголь",
    "#minecraft:leaves": "Любые листья",
    "#minecraft:copper": "Медный блок",
    "#paper:dyes_settag": "Любой краситель",
    "#pylon:rocks": "Камень или другая порода",
    # Minecraft ru_ru, asset index 32. These keys are absent from ARC's vanilla dictionary.
    "minecraft:sulfur": "Сера",
    "minecraft:copper_nugget": "Кусочек меди",
    "minecraft:pale_oak_leaves": "Листья бледного дуба",
    "minecraft:pale_oak_sapling": "Саженец бледного дуба",
    "minecraft:closed_eyeblossom": "Закрытая глазалия",
    "minecraft:open_eyeblossom": "Раскрытая глазалия",
}
HEALING_POTION = 'minecraft:potion[potion_contents={potion:"healing"}]'

# Rebar 0.48.0, recipe/vanilla/Cooking.kt. Values are ticks, including the campfire override.
COOKING = {
    "blasting": ("blast_furnace", 100), "smelting": ("furnace", 200),
    "smoking": ("smoker", 100), "campfire_cooking": ("campfire", 600),
}
STATIONS = {
    "assembling": "assembly_table", "bloomery_display": "bloomery", "casting": "casting_unit",
    "forging_display": "bronze_anvil", "forming": "forming_table", "molding": "brick_mold",
    "pipe_bending": "hydraulic_pipe_bender", "melting": "smeltery_hopper",
    "smeltery": "smeltery_controller", "hydraulic_purification": "manual_hydraulic_purifier",
}
# PylonFluids.java defines these properties directly. SmelteryHopper checks them on insertion.
MELTING_POINTS = {
    "pylon:sulfur": 112.8, "pylon:tin": 231.9, "pylon:copper": 1083, "pylon:iron": 1538,
    "pylon:bronze": 950, "pylon:gold": 1064, "pylon:steel": 1410,
}


def stack(value):
    if isinstance(value, str):
        return value, 1
    (pair,) = value.items()
    key, count = pair
    if type(count) is not int or count < 1:
        raise ValueError(f"Invalid stack: {value}")
    return key, count


def liquid(value):
    key, amount = stack(value)
    return {"fluid:" + key: amount}


def grid(config):
    """Preserve empty cells, including leading and trailing spaces in short recipes."""
    pattern = config.get("pattern") or config["shape"]
    keys = config["key"]
    if not 1 <= len(pattern) <= 3 or any(len(row) != 3 for row in pattern):
        raise ValueError(f"Unsupported shape: {pattern}")
    amounts = Counter(keys[ch] for row in pattern for ch in row if ch != " ")
    numbers = {item: str(i) for i, item in enumerate(amounts, 1)}
    rows = ["".join(numbers[keys[ch]] if ch != " " else " " for ch in row) for row in pattern]
    return [{key: amount} for key, amount in amounts.items()], rows + ["   "] * (3 - len(rows))


def number(value):
    return f"{value:g}".replace(".", ",")


def mixing_notes(enriched=False):
    return ["Под котлом нужен огонь на обогащённой почве душ."
            if enriched else "Разведите огонь под котлом.",
            "Налейте жидкость и бросьте в неё предметы.",
            "ПКМ по котлу, не приседая."]


def scaled_fluids(ratios, scale):
    # SmelteryRecipe normalises both sides by the same factor. Keep the ratios exact.
    amounts = {key: Fraction(str(value)) * scale for key, value in ratios.items()}
    if any(v.denominator != 1 for v in amounts.values()):
        raise ValueError(f"Fractional volumes at scale {scale}: {ratios}")
    return {k: int(v) for k, v in amounts.items()}


def powered_options(settings, machine, spec):
    """Same Rebar recipe on alternative machines, with each machine's own input."""
    diesel = settings["diesel_" + machine]
    electric = settings["electric_" + machine]
    interval = diesel["tick-interval"]
    if machine == "grindstone":
        ticks = spec["cycles"] * settings["grindstone"]["cycle-duration-ticks"]
    elif machine == "brick_molder":
        ticks = spec["cycles"] * interval * diesel["ticks-per-molding-cycle"]
    else:
        # GenericPipeBender rounds the duration. DieselPipeBender charges full machine ticks.
        ticks = int(spec["time-ticks"] / diesel["speed"] + 0.5)
    fuel = ceil(ticks / interval) * interval * diesel["diesel-per-second"] / 20
    if machine == "grindstone":
        return f"С приводом — {number(fuel)} мВ биодизеля или {electric['power-usage']} Вт."
    return f"Дизельный — {number(fuel)} мВ биодизеля, электрический — {electric['power-usage']} Вт."


def load_names(ops):
    plugins = ops / "classic_survival/plugins"
    ru = yaml.safe_load((plugins / "Rebar/lang/pylon/ru.yml").read_bytes())
    vanilla = json.loads((plugins / "ARC/lang.json").read_text(encoding="utf-8"))
    names = {f"minecraft:{key.split('.', 2)[2]}": value for key, value in vanilla.items()
             if key.startswith(("block.minecraft.", "item.minecraft."))}
    names.update({"pylon:" + key: re.sub("<[^>]+>", "", value["name"])
                  for key, value in ru["item"].items() if "name" in value})
    names.update({"fluid:pylon:" + key: re.sub("<[^>]+>", "", value)
                  for key, value in ru["fluid"].items() if isinstance(value, str)})
    names.update(LABELS)
    names[HEALING_POTION] = vanilla["item.minecraft.potion.effect.healing"]
    # Keep labels identical to the existing shared catalogue on Spawn.
    catalog = {}
    for row in (RESOURCES / "research-catalog.tsv").read_text(encoding="utf-8").splitlines():
        research, _, _, cost, key, name, *_ = row.split("\t")
        catalog[key] = (research, int(cost))
        names[key] = name
    return names, catalog


def generate(jar, ops):
    if hashlib.sha256(jar.read_bytes()).hexdigest() != PYLON_SHA256:
        raise ValueError("Expected the verified Pylon 0.46.0-26.3 release. Review its settings and code before upgrading.")
    names, catalog = load_names(ops)
    with ZipFile(jar) as archive:
        def read(path):
            return yaml.safe_load(archive.read(path))

        unlocks = {item: ("pylon:" + key, research["cost"])
                   for key, research in read("researches.yml").items() for item in research["unlocks"]}
        if catalog != unlocks:
            raise ValueError("The ARC research catalogue no longer matches this Pylon build")
        configs = {Path(file).stem: read(file) for file in archive.namelist()
                   if file.startswith("recipes/") and file.endswith(".yml")}
        settings = {Path(file).stem: read(file) for file in archive.namelist()
                    if file.startswith("settings/") and file.endswith(".yml")}
        rocks = read("tags/item.yml")["pylon:rocks"]

    def ingredient(raw):
        key, amount = stack(raw)
        name = names[key]
        if key == HEALING_POTION:
            key = "minecraft:potion"
        unit = " мВ" if key.startswith("fluid:") else ""
        return {"id": key, "name": name, "amount": str(amount) + unit}

    rows = []

    def add(kind, key, result, inputs, notes=(), *, shape=(), station=None, priority=0, chance=None):
        item, count = stack(result)
        # Retain bread, leather, etc. for reverse lookup, but omit vanilla-to-vanilla processing.
        if item.startswith("minecraft:") and not any(stack(v)[0].startswith("pylon:") for v in inputs):
            return
        if station is None:
            station = "pylon:" + STATIONS.get(kind, kind)
        namespace = "minecraft" if kind in COOKING or kind.startswith("crafting_") else "pylon"
        label = "Сборка в мире" if kind == "world_formation" else names[station]
        row = dict(id=key, type=f"{namespace}:{kind}", station=label, result=item,
                   resultName=names[item], count=count, ingredients=[ingredient(v) for v in inputs],
                   shape=list(shape), notes=list(notes))
        if kind != "world_formation" and station.startswith("pylon:"):
            row["stationId"] = station
        if chance is not None:
            row["chance"] = chance
        rows.append((priority, row))

    def fluid_recipe(kind, key, fluid, volume, inputs, notes, **kwargs):
        add(kind, key, liquid({fluid: volume}), inputs, notes, **kwargs)

    for kind, entries in configs.items():
        for key, spec in entries.items():
            priority = spec.get("priority", 0)
            result = spec.get("result")
            notes, shape, station = [], [], None
            if kind in ("crafting_shaped", "shimmer_altar"):
                inputs, shape = grid(spec)
                if kind == "crafting_shaped":
                    station = "minecraft:crafting_table"
                else:
                    notes = ["Крайние предметы выложите на пьедесталы.",
                             f"Центральным предметом запустите ритуал на {spec['time-seconds']} с."]
            elif kind == "crafting_shapeless":
                station, inputs = "minecraft:crafting_table", spec["ingredients"]
                notes = ["Порядок не важен."]
            elif kind in COOKING:
                furnace, ticks = COOKING[kind]
                station, inputs = "minecraft:" + furnace, [spec["ingredient"]]
                notes = [f"Время приготовления — {number(spec.get('cookingtime', ticks) / 20)} с."]
            elif kind == "assembling":
                tool = {"hammer": "Молот", "screwdriver": "Отвёртка", "redstone_soldering_iron": "Паяльник"}
                actions = [f"{tool[s['tool']]} ×{s['clicks']}" for s in spec["steps"]]
                notes = [" → ".join(actions[i:i + 3]) for i in range(0, len(actions), 3)]
                for output in spec["results"]:
                    add(kind, key, output, spec["inputs"], notes, priority=priority)
                continue
            elif kind == "casting":
                inputs = [spec["mold"], liquid(spec["input"])]
                notes = ["После отливки форма остаётся в машине."]
            elif kind == "crude_alloy_furnace":
                inputs = [spec["input1"], spec["input2"]]
                notes = [f"На плавку нужно {number(spec['time-ticks'] / 20)} с."]
            elif kind == "drilling_display":
                station = spec["drill"]
                drill = settings[station.split(":")[1]]
                if drill["output"] != result:
                    raise ValueError(f"Drill and guide disagree for {key}")
                seconds = drill["rotation-duration-ticks"] * drill["rotations-per-cycle"] // 20
                inputs = []
                if "hydraulic-fluid-usage" in drill:
                    amount = drill["hydraulic-fluid-usage"] * seconds
                    inputs = [liquid({"pylon:hydraulic_fluid": amount})]
                    notes = [f"За {seconds} с на выходе также будет {amount} мВ грязной гидрожидкости."]
                    fluid_recipe(kind, key, "pylon:dirty_hydraulic_fluid", amount, inputs,
                                 [f"Цикл бурения длится {seconds} с.", "Заберите жидкость из выходного порта."],
                                 station=station)
                elif "diesel-usage" in drill:
                    inputs = [liquid({"pylon:biodiesel": drill["diesel-usage"] * seconds})]
                    notes = [f"Один цикл бурения занимает {seconds} с."]
                else:
                    walls = ("9 булыжных оград" if station == "pylon:manual_core_drill"
                             else "9 оград из полированного глубинного сланца")
                    notes = ["Спереди рычаг ручного колонкового бура.",
                             f"Нужны {walls}.",
                             "Слева, справа и сзади — по 3 ограды.",
                             "Ставьте от уровня бура вниз.",
                             f"ПКМ по рычагу стоя. Цикл — {seconds} с."]
            elif kind == "grindstone":
                inputs, result = [spec["input"]], spec["results"]
                material = "с пшеницей" if inputs[0] == "minecraft:wheat" else "с сырьём"
                notes = ["Установите рукоять сверху на жёрнов.",
                         f"ПКМ по жёрнову {material} в руке.",
                         f"ПКМ по рукояти стоя. Оборотов — {spec['cycles']}."]
                if inputs[0] == "#pylon:rocks":
                    choices = ", ".join(names[item].lower() for item in rocks)
                    notes = [f"Рукоять сверху. Оборотов — {spec['cycles']}.",
                             "ПКМ по жёрнову, затем по рукояти.", f"Подойдут {choices}."]
                notes.append(powered_options(settings, "grindstone", spec))
                if isinstance(result, list):
                    # WeightedSet.getRandom() selects a single result per operation.
                    total = sum(v["weight"] for v in result)
                    for option in result:
                        percent = number(round(100 * option["weight"] / total, 2))
                        add(kind, key, option["value"], inputs, [f"Шанс — около {percent} %.", *notes],
                            priority=priority, chance=percent)
                    continue
            elif kind == "hammer":
                inputs = [spec["input"]]
                level = spec["mining-level"]
                station = f"pylon:{level}_hammer"
                base = names[settings[level + "_hammer"]["base-block"]].lower()
                hits = spec["uses"]
                notes = [f"Бросьте предмет на {base}.", f"Ударьте по основанию {hits} {'раз' if hits == 1 else 'раза'}.",
                         "Подойдёт и более мощный молот со своим основанием."]
            elif kind == "kiln":
                result = spec["output-item"]
                inputs = [spec[k] for k in ("input1", "input2") if k in spec]
                notes = [f"Минимум {spec['temperature']} °C. Время — {number(spec['time-ticks'] / 20)} с."]
                if "output-fluid" in spec:
                    fluid = names["fluid:" + spec["output-fluid"]]
                    byproduct, count = stack(result)
                    fluid_recipe(kind, key, spec["output-fluid"], spec["output-fluid-amount"], inputs,
                                 [*notes, f"Также получится {names[byproduct].lower()} ×{count}."],
                                 priority=priority)
                    notes.append(f"Также на выходе — {fluid.lower()}, {spec['output-fluid-amount']} мВ.")
            elif kind == "mixing_pot":
                result = spec["output"]
                if "fluid:" + stack(result)[0] in names:
                    result = liquid(result)
                inputs = [*spec["input-items"], liquid(spec["input-fluid"])]
                notes = mixing_notes(spec.get("requires-enriched-fire"))
            elif kind == "pipe_bending":
                amount = settings["hydraulic_pipe_bender"]["hydraulic-fluid-usage"] * spec["time-ticks"] // 20
                inputs = [spec["input"], liquid({"pylon:hydraulic_fluid": amount})]
                notes = [f"За {number(spec['time-ticks'] / 20)} с вернётся {amount} мВ грязной гидрожидкости.",
                         "Другие трубогибы работают без гидрожидкости.", powered_options(settings, "pipe_bender", spec)]
                fluid_recipe(kind, key, "pylon:dirty_hydraulic_fluid", amount, inputs,
                             ["Согните заготовку на гидравлическом трубогибе.",
                              "Отведите жидкость через выходную трубу."])
            elif kind == "silo_converter":
                inputs = [spec["material"]]
                notes = ["Добавьте одно хранилище другого типа.", "Всё содержимое должно помещаться в новое."]
            elif kind in ("forming", "molding", "bloomery_display", "forging_display"):
                inputs = [spec["input"]]
                if kind == "molding":
                    notes = [f"Поставьте смесь и примените форму {spec['cycles']} раз.",
                             "Можно использовать формовщик кирпичей.", powered_options(settings, "brick_molder", spec)]
                elif kind == "forming":
                    notes = ["Положите глину на стол и выберите нужную форму."]
                elif kind == "bloomery_display":
                    notes = ["Загрузите железо в горн. Доставайте горячую крицу клещами."]
                else:
                    notes = ["Выровняйте горячую крицу молотом и клещами.", "Оставьте остывать на наковальне."]
            elif kind == "press":
                inputs = [spec["input"]]
                result = liquid({"pylon:plant_oil": spec["oil-amount"]})
                seconds = settings["press"]["time-per-item-ticks"] / 20
                notes = ["Бросьте растение в пресс.", "ПКМ по прессу, не приседая.",
                         f"Один отжим занимает {number(seconds)} с."]
            elif kind == "melting":
                inputs = [spec["input"]]
                notes = [f"Нагрейте плавильню до {number(MELTING_POINTS[result])} °C.",
                         "Подайте предмет через воронку."]
                result = liquid({result: spec["amount"]})
            elif kind == "smeltery":
                # Show proportional reactions per bucket, and larger batches as defined in the JAR.
                scale = 1000 if max(spec["inputs"].values()) <= 1 else 1
                reactants = scaled_fluids(spec["inputs"], scale)
                products = scaled_fluids(spec["outputs"], scale)
                inputs = [liquid({k: v}) for k, v in reactants.items()]
                for fluid, amount in products.items():
                    if fluid in reactants:
                        # Gold processing returns only part of its mercury. It cannot produce mercury.
                        continue
                    notes = [f"Нагрейте плавильню до {spec['temperature']} °C.",
                             "Подайте жидкости через входные порты."]
                    for other, qty in products.items():
                        if other != fluid:
                            notes.append(f"Ещё — {names['fluid:' + other].lower()}, {qty} мВ.")
                    fluid_recipe(kind, key, fluid, amount, inputs, notes)
                continue
            elif kind == "crucible" and "pylon:water" in spec["output"]:
                inputs = [spec["input-item"]]
                result = liquid(spec["output"])
                notes = ["Поставьте тигель над источником тепла.", "ПКМ по тигелю с листьями в руке."]
            elif kind in ("crucible", "gas_turbine", "heat_exchanger", "table_saw"):
                # Lava and exhaust/steam circuits are outside the ingredient chains of this atlas.
                continue
            else:
                raise ValueError(f"Unhandled recipe type: {kind}")
            add(kind, key, result, inputs, notes, shape=shape, station=station, priority=priority)

    # PylonRecipes.initCollimator and Collimator.tick (Y < 0).
    config = settings["collimator"]
    add("collimator", "pylon:collimator", "pylon:cohesive_unit",
        [liquid({"pylon:obscyra": config["obscyra-per-cohesive-unit"]})],
        ["Установите коллиматор ниже Y = 0.", f"Обработка занимает {config['seconds-per-cohesive-unit']} с."])

    # PylonFluids and Slurry.onRegister add both mixing and straining recipes at startup.
    for fluid, output in (("coal", "coal_dust"), ("carbon", "carbon"), ("raw_tin", "crushed_raw_tin"),
                          ("raw_copper", "crushed_raw_copper"), ("raw_iron", "crushed_raw_iron"),
                          ("raw_gold", "crushed_raw_gold"), ("sponge_iron", "sponge_iron"), ("redstone", "redstone")):
        key = f"pylon:slurry_{fluid}"
        amount = 500 if fluid == "sponge_iron" else 1000
        item = ("minecraft:" if fluid == "redstone" else "pylon:") + output
        fluid_recipe("mixing_pot", key, key, amount, [item, liquid({"pylon:slurry": amount})], mixing_notes(),
                     priority=-1 if fluid == "sponge_iron" else 0)
        add("fluid_strainer", key, item, [liquid({key: amount})],
            [f"После фильтрации останется {amount} мВ пульпы."])
        fluid_recipe("fluid_strainer", key, "pylon:slurry", amount, [liquid({key: amount})],
                     ["Пропустите жидкость через фильтр.", f"В фильтре останется предмет «{names[item]}»."],
                     priority=-2)

    # SingleRecipe definitions in PylonRecipes and the corresponding machine implementations.
    config = settings["fermenter"]
    fluid_recipe("fermenter", "pylon:fermenter", "pylon:ethanol", config["ethanol-per-sugarcane"],
                 ["minecraft:sugar_cane"], ["Загрузите тростник во входной порт.",
                                             "Чем больше тростника, тем быстрее брожение."])
    config = settings["biorefinery"]
    ratio = {f"pylon:{f}": config[f.replace('_', '-') + "-per-mb-of-biodiesel"] for f in ("ethanol", "plant_oil")}
    fluid_recipe("biorefinery", "pylon:biorefinery", "pylon:biodiesel", 1000,
                 [liquid({k: v}) for k, v in scaled_fluids(ratio, 1000).items()],
                 ["Подайте жидкости в отдельные порты.", "Добавьте печное топливо.",
                  f"Производительность — до {config['biodiesel-per-second']} мВ/с."])
    config = settings["manual_hydraulic_purifier"]
    # ManualHydraulicPurifier transfers the full volume. The efficiency setting is only in lore.
    amount = config["hydraulic-fluid-per-cycle"]
    fluid_recipe("hydraulic_purification", "pylon:hydraulic_purification", "pylon:hydraulic_fluid", amount,
                 [liquid({"pylon:dirty_hydraulic_fluid": amount})],
                 ["ПКМ по очистителю, не приседая.", f"Очистка занимает {number(config['cycle-duration'] / 20)} с."])

    # World sources from PylonUtils.handleFluidTankRightClick, WaterPump and ExperienceDrain.
    fluid_recipe("bucket_transfer", "pylon:water_bucket", "pylon:water", 1000, ["minecraft:water_bucket"],
                 ["ПКМ с ведром воды по пустому котлу."], station="pylon:mixing_pot", priority=2)
    fluid_recipe("water_pump", "pylon:water_pump", "pylon:water", int(settings["water_pump"]["water-per-second"]),
                 [], ["Поставьте насос над источником воды.", "Подключите трубу сверху.",
                      "Выход указан за одну секунду."], priority=1)
    drain = settings["experience_drain"]
    fluid_recipe("experience_drain", "pylon:experience_drain", "pylon:liquid_xp", 1, [],
                 ["Присядьте на сборщике опыта.", "За каждое очко опыта вы получите 1 мВ.",
                  f"Списывается до {drain['xp-drain-amount']} очков за тик.", "Встаньте, чтобы прекратить отбор."])

    # Additional world interactions without a registered Rebar recipe.
    for engine in ("diesel", "hydraulic"):
        machine = f"{engine}_experience_bottler"
        config = settings[machine]
        inputs = ["minecraft:glass_bottle", liquid({"pylon:liquid_xp": settings["liquid_xp_bottle_1"]["experience-amount"]}),
                  liquid({config["input-fluid"]: config["input-fluid-amount"]})]
        notes = [f"Розлив занимает {number(config['bottle-production-time-seconds'])} с."]
        if "output-fluid" in config:
            fluid_recipe("experience_bottling", "pylon:" + machine, config["output-fluid"],
                         config["output-fluid-amount"], inputs,
                         [*notes, "Заберите бутылочку опыта и отведите жидкость."], station="pylon:" + machine)
            notes.append(f"Также на выходе — {config['output-fluid-amount']} мВ грязной гидрожидкости.")
        add("experience_bottling", "pylon:" + machine, "pylon:liquid_xp_bottle_1", inputs, notes, station="pylon:" + machine)
    add("world_formation", "pylon:bloomery", "pylon:bloomery", ["minecraft:coal_block", "pylon:gypsum_dust"],
        ["Поставьте угольный блок и бросьте на него пыль.", "Подожгите блок сверху.",
         "Для работы нужны 4 блока огнеупорных кирпичей."])

    # The guide orders a given item's recipes by descending priority, keeping ties stable.
    result = [row for _, row in sorted(rows, key=lambda pair: (pair[1]["result"], -pair[0]))]
    missing = set(catalog) - {row["result"] for row in result}
    if missing != WITHOUT_RECIPE:
        raise ValueError(f"Unexpected set of missing recipes: {missing}")
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("jar", type=Path)
    parser.add_argument("--ops", type=Path, default=ROOT.parent / "ruscrafting-ops")
    parser.add_argument("--check", action="store_true", help="Compare the generated data without writing it")
    args = parser.parse_args()
    rows = generate(args.jar, args.ops)
    raw = "[\n" + ",\n".join("  " + json.dumps(row, ensure_ascii=False) for row in rows) + "\n]\n"
    target = RESOURCES / "recipes.json"
    if args.check:
        if target.read_bytes() != raw.encode("utf-8"):
            parser.error(f"{target} does not match the Pylon release and the local dictionaries")
    else:
        target.write_text(raw, encoding="utf-8")
    print(f"{len(rows)} recipes for {len({r['result'] for r in rows})} distinct outputs")


if __name__ == "__main__":
    main()
