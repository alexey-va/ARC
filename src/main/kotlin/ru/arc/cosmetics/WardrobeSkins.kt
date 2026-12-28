package ru.arc.cosmetics

import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import org.bukkit.plugin.messaging.PluginMessageListener
import ru.arc.core.LifecycleTaskScope
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.util.Base64
import java.util.UUID
import java.util.concurrent.CompletableFuture

internal data class SkinPreset(val id: String, val name: String, val texture: String)
internal sealed interface SkinChoice {
    data class Preset(val id: String) : SkinChoice
    data class Nickname(val name: String) : SkinChoice
    data class Upload(val url: String) : SkinChoice
    data object Clear : SkinChoice
}

internal enum class SkinResult {
    APPLIED, CLEARED, DENIED, INVALID_NAME, INVALID_URL, NOT_FOUND, COOLDOWN, UNAVAILABLE, TIMEOUT, SAVED, CONFLICT
}

internal interface WardrobeSkins : AutoCloseable {
    fun allowed(player: Player): Boolean
    fun canUpload(player: Player): Boolean
    fun canClear(player: Player): Boolean
    fun presets(): List<SkinPreset>
    fun apply(player: Player, choice: SkinChoice): CompletableFuture<SkinResult>
    override fun close() = Unit

    object Unavailable : WardrobeSkins {
        override fun allowed(player: Player) = false
        override fun canUpload(player: Player) = false
        override fun canClear(player: Player) = false
        override fun presets() = emptyList<SkinPreset>()
        override fun apply(player: Player, choice: SkinChoice) = CompletableFuture.completedFuture(SkinResult.UNAVAILABLE)
    }
}

/** Paper owns the dialog and its nonce. Only the current Velocity connection can change a skin. */
internal class WardrobeSkinChannel(private val plugin: Plugin) : WardrobeSkins, PluginMessageListener {
    private val messenger = plugin.server.messenger
    private val tasks = LifecycleTaskScope()
    private val pending = mutableMapOf<UUID, Pending>()
    private var closed = false
    private class Pending(val player: Player, val id: UUID, val result: CompletableFuture<SkinResult>)

    init {
        messenger.registerOutgoingPluginChannel(plugin, CHANNEL)
        messenger.registerIncomingPluginChannel(plugin, CHANNEL, this)
    }

    override fun allowed(player: Player) = !closed && player.hasPermission("skinsrestorer.command") &&
        player.hasPermission("skinsrestorer.command.gui") && player.hasPermission("skinsrestorer.command.set")

    override fun canUpload(player: Player) = allowed(player) && player.hasPermission("skinsrestorer.command.set.url")
    override fun canClear(player: Player) = allowed(player) && player.hasPermission("skinsrestorer.command.clear")
    override fun presets() = wardrobePresets

    override fun apply(player: Player, choice: SkinChoice): CompletableFuture<SkinResult> {
        fun done(result: SkinResult) = CompletableFuture.completedFuture(result)
        if (!allowed(player) || choice is SkinChoice.Upload && !canUpload(player) ||
            choice == SkinChoice.Clear && !canClear(player)) return done(SkinResult.DENIED)
        if (!player.isOnline || CHANNEL !in player.listeningPluginChannels) return done(SkinResult.UNAVAILABLE)
        val uuid = player.uniqueId
        pending[uuid]?.let { previous ->
            if (previous.player === player) return done(SkinResult.COOLDOWN)
            pending.remove(uuid)
            previous.result.complete(SkinResult.UNAVAILABLE)
        }
        val request = Pending(player, UUID.randomUUID(), CompletableFuture())
        val bytes = encodeSkinChoice(request.id, choice) ?: return done(when (choice) {
            is SkinChoice.Nickname -> SkinResult.INVALID_NAME
            is SkinChoice.Upload -> SkinResult.INVALID_URL
            else -> SkinResult.NOT_FOUND
        })
        pending[uuid] = request
        val timeout = tasks.runLater(20L * 65) {
            if (pending.remove(uuid, request)) request.result.complete(SkinResult.TIMEOUT)
        }
        request.result.whenComplete { _, _ -> timeout?.cancel() }
        try {
            player.sendPluginMessage(plugin, CHANNEL, bytes)
        } catch (_: RuntimeException) {
            pending.remove(uuid, request)
            request.result.complete(SkinResult.UNAVAILABLE)
        }
        return request.result
    }

    override fun onPluginMessageReceived(channel: String, player: Player, message: ByteArray) {
        if (channel != CHANNEL || closed || message.size !in 19..48) return
        val request = pending[player.uniqueId] ?: return
        if (request.player !== player || !player.isOnline) return
        val input = DataInputStream(message.inputStream())
        val result = try {
            if (UUID(input.readLong(), input.readLong()) != request.id) return
            val code = input.readUTF()
            if (input.available() != 0) return
            SkinResult.entries.firstOrNull { it.name == code } ?: return
        } catch (_: IOException) { return }
        pending.remove(player.uniqueId)
        request.result.complete(result)
    }

    override fun close() {
        closed = true
        messenger.unregisterIncomingPluginChannel(plugin, CHANNEL, this)
        messenger.unregisterOutgoingPluginChannel(plugin, CHANNEL)
        tasks.close()
        pending.values.toList().forEach { it.result.complete(SkinResult.UNAVAILABLE) }
        pending.clear()
    }

    private companion object {
        const val CHANNEL = "arc:wardrobe_skin_v1"
    }
}

internal fun encodeSkinChoice(id: UUID, choice: SkinChoice): ByteArray? {
    val (action, value) = when (choice) {
        is SkinChoice.Preset -> "PRESET" to (choice.id.takeIf { key -> wardrobePresets.any { it.id == key } } ?: return null)
        is SkinChoice.Nickname -> "NICKNAME" to (choice.name.trim().takeIf { it.matches(Regex("[A-Za-z0-9_]{3,16}")) } ?: return null)
        is SkinChoice.Upload -> "UPLOAD" to (choice.url.trim().takeIf { it.length <= 512 && it.startsWith("https://") } ?: return null)
        SkinChoice.Clear -> "CLEAR" to ""
    }
    val buffer = ByteArrayOutputStream()
    DataOutputStream(buffer).use {
        it.writeLong(id.mostSignificantBits)
        it.writeLong(id.leastSignificantBits)
        it.writeUTF(action)
        it.writeUTF(value)
    }
    return buffer.toByteArray()
}

// Head previews use just the public texture hashes from SkinsRestorer recommendations.
// The signed property for the actual skin is resolved by ID on the proxy.
private fun preset(id: String, name: String, hash: String): SkinPreset {
    val property = """{"textures":{"SKIN":{"url":"https://textures.minecraft.net/texture/$hash"}}}"""
    return SkinPreset(id, name, Base64.getEncoder().encodeToString(property.toByteArray()))
}

internal val wardrobePresets = listOf(
    preset("knight", "Рыцарь", "4aaee68d3b498eb753f753458124958f17a897703a23d87eba3d3471a5854544"),
    preset("pirate", "Пират", "a84854802dd073632921e8f5732527186a8ac88ae93e646c9e31dce19376a9ca"),
    preset("boy-viking", "Викинг", "e70cf084a040c82859f5e9dfa5f91ff41721196a846f9a4205bfae49518ba962"),
    preset("girl-wizzard", "Волшебница", "68cba595a57d795d3d0338d9f924d0bb8f523904b6d68a38401835389c3e0122"),
    preset("investigator", "Сыщик", "d860b42fa018921ee17ef4c413970ea42d76258046ebe31592c5cab85600e196"),
    preset("space-suit", "Космонавт", "f7f9315248aeb6f0ae9c5028e3bb7fc47db6692edf9f5949fd82a7076f701af9"),
    preset("fox", "Лиса", "c823bceddc2ad07ccbe585ac68a06d8834086869f261d3becb08884633a51f53"),
    preset("panda", "Панда", "33fcffc6da075e8e5d003b483c05886694510e3ae54593dd0670175205a5519b"),
    preset("capybara", "Капибара", "4558a173087511a4a48853de71373ea8f502b04ecc776d4413a45393a0ea995c"),
    preset("frog", "Лягушка", "e0d3fc0838a1009d3c56fd33fddeefabfb1f3ffe2679cff0760b41220f734fc6"),
    preset("pinguin", "Пингвин", "39c88e18ebc1a9da89e148823a8ebbf01e1fc6a9df6534425a2bda3dccf325cf"),
    preset("polar-bear", "Белый медведь", "1e98779e8151814f3c816b7a9712eca996d32427320a19ac80d4a96d59f3e5d4"),
    preset("mc-cat", "Кот", "e5f2958cd72533c80d974076d16727db89dbed06eb8163e4939e540fa35fb2e5"),
    preset("desert-cat", "Кот пустыни", "e6f25d209cac00fcd859bf2d42afdc2e699bafd77f22d8bae8c859bb5b5d0c24"),
    preset("cat-with-boots", "Кот в сапогах", "fd8a18dff27c44788592a1d6652e6f3a1cdf0678a90e76b511e32aada267c8c9"),
    preset("dog-meme", "Пёс-мем", "741f2fbf21c91a3ec07f377197c5a4008cfc967b38d5001fc6e76bcd750b119"),
    preset("dog-boss", "Пёс-босс", "4dacd406a6fa648f15648e894159aab96c5e4fcfd4c05634d0be71697d43157a"),
    preset("green-bird", "Попугай", "cb50beab76e56472637c304a54b330780e278decb017707bf7604e484e4d6c9f"),
    preset("bear", "Медведь", "a5eedc785746f1a20cf3de2e0bfe64142789be5c0eee0581ffd2532389e35329"),
    preset("angry-bear", "Злой медведь", "62d8fd3aa5617b1dac0aae9c81f6dd70ad93a59942f460d27e4d55a5cb8918e8"),
    preset("russian-bear", "Мишка в шапке", "b0311af964f0b22fb3b8c0866a5846735c80dfdb3d02a45f90e52d251161e47a"),
    preset("turtle", "Черепаха", "e937a3f44147dc752e8a9c7e6e230d7db0ab75e0490c00bf2765369510372104"),
    preset("sad-frog", "Жабка", "2d3b89b736fdc3ac1c224f3882d88e1703c9baa6fc2e4ee305b243a677f35608"),
    preset("boy-axolotl", "Аксолотль", "83a28c7c2512601a45c780617692ba7125fb11ff7e7c53d1a70b8ca8015b286"),
    preset("king-pig", "Свин-король", "7fe9725c950472e469b9fccae32f61bcefebdb5ea9ce9c92d58171ffb7a336fe"),
    preset("stylish-pig-king", "Свин в очках", "1ed22a0e8cb71079d70f7e6824d9857ec716b336fa9984816dc322727de32a6f"),
    preset("pig-with-frog-shit", "Свин и жаба", "cb30bc41e5f9f45b52ea5c48f39e4d7a78a952e41b9a2f59b6e03b8410dd79a2"),
    preset("boss-chicken", "Курица-босс", "a5910e30b6ddd5b75f1b60e9e5eaa64d2ed4669be58f760aae4d87961dc4ccdf"),
    preset("chicken-boss", "Петух-босс", "bff7c3f9631b4ea3454a873edffaf2026b922a6aa6f91afd697e1cd78f1803fa"),
    preset("chicken-light-blue-sweater", "Цыплёнок", "157bb687598fc6f1457a171985bbef72eb5397a7776180fa310b05cb4ef1caf7"),
    preset("blue-creeper", "Синий крипер", "917d653352182b67b6be44d0d5ac6d8c8b156f7c42b1d0594d2d5ae81783094d"),
    preset("creeper-boss", "Крипер-босс", "64884150beb9c3cff44849d9f219ebb33aa38a405ca0e258caec38fa6333b66a"),
    preset("rainbow-slime", "Радужный куб", "e4853aadd2796f9f8bed2d891c689e51eecf6bfd5221fbdbfce98764cf5c1ea5"),
    preset("zombie-bot", "Зомби-бот", "e3305e2cb6ff02f23f44ffbf864877ff5e4129f200501b638313854aed9b67c3"),
    preset("villager", "Житель", "bc6f81af31e0dcd4fee4bbb0797de0c0a95499af2e03a364248a4052017b3e6d"),
    preset("mc-steve", "Стив", "cd17f453c69e60760f0ab8427b03fea723e8662a7f775433c16d100d610219fa"),
    preset("medival", "Латник", "83bed4bbd796a91a2f19f16e9c0211db11a3f80943e0e9c82e6313b59edd8191"),
    preset("old-wizard", "Старый маг", "f6ed92849b5c887c61d4ec8474c5f422f720f7537245992fe49891a71994d3ab"),
    preset("boy-wizzard", "Чародей", "6f6aa4f1d20f719f462ae4fb0d598f34b336ee3a8dd1e23afeb3a1d4f1c9d933"),
    preset("gnome", "Гном", "446d14fbc9770072360e4bbc221fa4b65ea08ca689fe7cc675a05ca35629a8ee"),
    preset("vampire", "Вампир", "9b40a1ee558dc716f4a37d57e5822ee6e9d031df747a3a180f26219f721f5edc"),
    preset("skull-boy", "Череп", "3354ece4251b82a2c093a9093af905926fb0c3d315f9b4258ae517417e93024c"),
    preset("girl-jedi", "Джедай", "329a467ed4b79e3779a776e56e72f896bb3bad921f8aba10320a5ab1729e3093"),
    preset("star-trooper", "Штурмовик", "dd85c62e99c880103b316f3f9a3c2fb5fe302b407e7d649ddea3888c4cad1123"),
    preset("police", "Полицейский", "a8757391df8ed4cf8e433efd95fd3bf8b6dd5cab7999790dccff296f39786280"),
    preset("incognito", "Инкогнито", "f05015f45144868f26ac713bab29611ba8f092899ee2a439141f7c8490bdd565"),
    preset("boy-prizoner", "Заключённый", "68c233d891c98766566a4543903fdafb278bc559855dcdd375dec9ffb4c1968d"),
    preset("girl-prizoner", "Узница", "f6de32c5face32c3bd31c9b9667d956ff057477c3c627b8725690f9bda9c373"),
    preset("boy-white-shirt", "В белом", "2dc74fff96dcd3de3c345674bd4b0afc2d67dbc33d37b208a26c114c4c18f270"),
    preset("boy-black-sweater", "В свитере", "71a7064af618ba6d5fddbde6a5b599dd35d51f34b2567a3a4c5a36e8798d8d12"),
    preset("boy-blue-sweater", "Синий свитер", "607adff9afdfd779d99f4dfd348d2c8d2d28abd9663b75e1f6616e2c79bbb3eb"),
    preset("girl-brown-sweater", "Какао", "8784bb9100480ee1325b2cd85bda91225470ac094ee1174b38807f700d72d2dc"),
    preset("girl-dark-red", "Бордо", "e3cc77b93534b3c2a747b0d4b55d8ceec49b47ae81ca50304655bc37c501bac5"),
    preset("flower-girl", "Цветочница", "c725a1532a8f221eb53aedeb2ef09d7ba9d70ed88b02a0565c179af751e9f72f"),
    preset("girl-emo", "Эмо", "7d6991af65133f15e13442635140fc254fc254e98c99e845834c258a437be01"),
    preset("school-girl", "Школьница", "435b1378117ea1d9cbeb41bc525d1f426284374f0bf7e347dc9456de94823067"),
    preset("boy-nike", "Спортсмен", "3e75ac505d27fea283991782c317653dfa89fea1e87cd9b067daa550f08777d9"),
    preset("boy-footballer", "Футболист", "b6b9a02eae10caf3fc4fc411dbf8e2c72e169a87802d3a18835bbc61834c67ff"),
    preset("boy-fighting-sport", "Боец", "10497342d3e80834a1c3bc3cc08b1089598efff7ff048b318285f85bba39b7d3"),
    preset("older-guy", "Старик", "985a5cf9237944cb0d55a3acd2b18ac3c0527ba2038475392e4b87bdfebe9a66"),
    preset("frog-girl", "Лягушонок", "eadf304ce7f771286e9fe4a112ebab9fd3bec77f50a95cf621cb903387d11d2"),
    preset("shark-girl", "Акула", "9775f2e1641b5c6bed4764b3b3b4ad392e4f15a780155dc201c766fdee4ce35f"),
    preset("spider-girl", "Паучиха", "15bf7c57b57fc22920be580d83100dbd93804955383ea609582427667aef0a45"),
    preset("anime-girl", "Аниме-герой", "eabd4efe80e8acf3024e303d5f16b853fe6f12d39aaf7eed79d87475788d0cd3"),
    preset("anime-boy", "Аниме-парень", "6240559f5cfc9f180c127c11d79e18ec6ed579a180d8d10738c3e51cee8695b5"),
    preset("power-anime-girl", "Пауэр", "6b30b1563d71f5b733b68f6259a4e640f00658866f5bd9dcce38f0e217f4076e"),
    preset("zenitsu", "Дзэницу", "e96c6309efc2bf90fb80d24aa3d3c571df7ba68467efbeb355bbde7359be8070"),
    preset("rem", "Рем", "5d872f0e8fb5371e0e86c02d8f87bed26908c60b6410a4a48ccd18956ea6b447"),
    preset("person-white-shirt", "Белый стиль", "3d85621a53acc1d0b305877cae985d4310a3aa770ac342cc17a5edb4c9c4cac"),
    preset("person-black-shirt", "Чёрный стиль", "1f5eaa74dd1df1912a1e1ab70f32ba008032ae0daa6bfe2b9ff137f9d8671930"),
    preset("red-steve", "Красный Стив", "308555bbb2cd158ea0fe3833aa5b8ca85519d03f3d03355cbc1ea48073ff0882"),
    preset("herobrine", "Херобрин", "d65f1de6d38ba9c84b0df424681e785c52302d43e773aaa384020923455f8965"),
    preset("minion", "Миньон", "ad48f095fb5e33a71a3a563a8703c5d538c2aaf60b2677c6dc379a73728b9069"),
    preset("discord-wumpus", "Вампус", "6c84d1a9095a63f47546720fe7f6edf03e12276e062b853e207a5c697f1e521"),
    preset("kermit", "Кермит", "1fa056ab42c519750cf7da45d9ea498476a9431f0db252c15e9f8ba130a520f7"),
    preset("samus", "Самус", "fd9c7dd551ac5479ba67acf31d0025cdb01c91fb8925283f8629305b3cf60e8a"),
    preset("pokemon", "Покемон", "ecb048661e432fc5fd3b40ceed57ac422a6bcb976257af209d83033540af71e"),
    preset("yoshi-mario", "Йоши", "293f9430104050470fb2eb6d2f204d63dc362660a9b1859f02b4b0588f9ebbcd"),
    preset("bluey", "Блуи", "ef254f72dc6a68ca764d90efac9b89614b5685d5ba65048170b79c03483a21e6"),
    preset("link", "Линк", "41b8dbada89f0ec4643b0591bc894dbb935cf0c12e34c6501c2888da37ac3b77"),
    preset("mario", "Марио", "b4ba66c146e83479eacc0617f77690d83c72bd8451f93cca760ae586c0328db5"),
    preset("teemo", "Тимо", "8a29a81f777e847932961125122b6a61b1e294aaa0f24ab7657bc0f8d01986ba"),
    preset("ninja-trurtle", "Ниндзя", "7500c0b8240768a3e1b3247c08226845e48f9990059f31db9dbef80810f25fdb"),
    preset("squidward", "Сквидвард", "ed2930974def0892799eb046c1b61a51148c4f54087c2ccc9680fbbc7fed7298"),
    preset("spider-man", "Человек-паук", "ae81cbfdf05d7a577f485b8aee8de712ae603bfb700c9a12a4848cf230f40a18"),
    preset("squid-game", "Охранник", "4a6f5d41c7b2ca5b1d1290065f53849f0fc7ab8f5efbe7c2fb814096fd2421d1"),
    preset("perry", "Перри", "f618390efc1aa52915ca37b441324b0b1bc325c5aaebc1fedbf3d35f8fc30c76"),
    preset("deadpool", "Дэдпул", "54a55c5f715cf8e33ddf294968f13701a5556125a0e265c6c875562d798b91c5"),
    preset("donald-duck", "Дональд Дак", "ed289e34142dab7abb5a334580f2687ca9677b6ac8773f5a840b0e4db9b418b5"),
    preset("tv", "Телевизор", "57a50934d6a0385165b6ad23d12dcc4730270aecb0277ba2ddf8efb6319b81d7"),
    preset("tree", "Дерево", "81280cc515d765b001c9f628a4f488b1a910effd38bc24e0b5aa64252e68068"),
    preset("smily-face", "Смайлик", "ca93f6fc40488f1877cda94a830b54e9f6f54ab58a5453bad5c947726dd1f473"),
    preset("sandwich", "Сэндвич", "92403a4152451f0375a1f8eb163d1628d07b430994c1402ea5e55b4f53a249ca"),
)
