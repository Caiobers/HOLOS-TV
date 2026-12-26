import UIKit

/// Abre um player por cima do que estiver na tela, esperando o anterior terminar de fechar.
///
/// Quem fecha um player responde o JS na hora, enquanto a animação de saída ainda corre, e o JS já pede o próximo
/// (próximo episódio, nova tentativa, troca para o player da Apple). O iOS ignora, sem erro, uma tela aberta sobre
/// outra que está saindo: o vídeo fechava e nada mais abria.
public enum HolosPresent {
    /// still: o pedido continua de pé? (o player pode ter sido fechado durante a espera)
    public static func show(_ vc: UIViewController, from host: UIViewController, wait: Int = 60,
                            still: @escaping () -> Bool = { true }, completion: (() -> Void)? = nil) {
        guard still() else { return }
        var top = host
        var leaving = false
        while let p = top.presentedViewController {
            if p.isBeingDismissed { leaving = true }
            top = p
        }
        if leaving && wait > 0 {
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.05) {
                show(vc, from: host, wait: wait - 1, still: still, completion: completion)
            }
            return
        }
        top.present(vc, animated: true, completion: completion)
    }
}
