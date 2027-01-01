import SwiftUI
import Foundation
import UIKit

@MainActor
final class AppDelegate: NSObject, UIApplicationDelegate {
    let grocery = Grocery()
}

@main
struct GroceryApp: App {
    @UIApplicationDelegateAdaptor(AppDelegate.self) private var delegate

    var body: some Scene {
        WindowGroup {
            GroceryScreen(model: delegate.grocery)
                .preferredColorScheme(.dark)
                .onOpenURL { url in delegate.grocery.handleIncomingURL(url) }
        }
    }
}
